import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { gameTestFailures } from './gametest-diagnostics.mjs';

// Reconstruct messages from recognized fields. Never copy a log line, URL or exception message.
const reasons = [
  ['resolution', /Could not resolve\b|Could not download\b/, 'Dependency resolution failed'],
  ['missing', /Could not find [\w.-]+:|ModuleVersionNotFoundException/, 'Module or artifact not found'],
  ['repository', /Could not (?:GET|HEAD|get resource|list versions)/, 'Repository request failed'],
  ['dns', /UnknownHostException|Name or service not known|Temporary failure in name resolution/, 'DNS lookup failed'],
  ['timeout', /timed out|TimeoutException/i, 'Request timed out'],
  ['connection', /Connection (?:refused|reset)|Network is unreachable/, 'Connection failed'],
  ['tls', /SSLHandshakeException|PKIX path|certificate_unknown/, 'TLS handshake or certificate failure'],
  ['metadata', /Could not parse (?:POM|module metadata)/, 'Invalid dependency metadata'],
  ['configuration', /A problem occurred configuring/, 'Project configuration failed'],
  ['variant', /No matching variant/, 'No matching dependency variant'],
  ['access', /Unauthorized|Forbidden|authentication required/i, 'Repository access denied'],
  ['rate-limit', /Too Many Requests/i, 'Too many requests'],
  ['integrity', /verification failed|checksum mismatch/i, 'Verification failed'],
  ['compilation', /Compilation failed/, 'Compilation failed'],
  ['runtime', /InvalidInjectionException/, 'InvalidInjectionException'],
  ['runtime', /Missing mods/, 'Missing mods'],
  ['gametest', /Could not find structure file/, 'Missing test structure'],
  ['gametest', /required tests failed/, 'Required tests failed'],
];

function summarize(text) {
  const messages = new Set();
  for (const raw of text.split(/\r?\n/)) {
    const line = raw.trim().slice(0, 4096);
    // Test failures have their own allowlist. Their payload is never repository metadata.
    if (/\[minecraft\/(?:LogTestReporter|GameTestServer)\]:/.test(line)) {
      if (/\[minecraft\/GameTestServer\]:\s+\d+ required tests failed/.test(line)) {
        messages.add('gametest: Required tests failed');
      }
      continue;
    }
    if (/^BUILD (FAILED|SUCCESSFUL)\b/.test(line)) messages.add(line.split(' ', 2).join(' '));
    const task = line.match(/^(?:> Task |Execution failed for task ')(:(?:(?:api|core|forge):)?[a-zA-Z0-9_-]{1,80})(?: FAILED\b|')/);
    if (task) messages.add('task=' + task[1]);
    const config = line.match(/\bconfiguration '((?::(?:api|core|forge))?:?[a-zA-Z0-9_.-]{1,100})'/i);
    if (config) messages.add('configuration=' + config[1]);
    const dependency = line.match(/(?:Could not (?:resolve|find|download)|Failed to resolve)\s+(?:[\w.+-]+ \()?([\w.-]{1,100}:[\w.-]{1,100}:[\w.+-]{1,120})(?=[\s)]|$)/i);
    if (dependency) messages.add('dependency=' + dependency[1].replace(/\.$/, ''));
    if (/Could not |Failed to |Caused by:|status code|^HTTP|^[>-]?\s*https?:/i.test(line)) {
      for (const url of line.matchAll(/https?:\/\/[^\s'"]+/gi)) {
        try {
          const host = new URL(url[0]).hostname;
          if (/^(?:[a-z0-9-]+\.)+[a-z]{2,24}$/.test(host)) {
            const method = line.match(/\b(GET|HEAD)\b/);
            messages.add('repository=' + host + (method ? ' method=' + method[1] : ''));
          }
        } catch {
          // A malformed URL must never fall back to raw output.
        }
      }
      const status = line.match(/(?:status code[: ]+|HTTP(?:\/[\d.]+)?\s+)([45]\d\d)\b/i);
      if (status) messages.add('http=' + status[1]);
    }
    for (const [category, pattern, message] of reasons) {
      if (pattern.test(line)) messages.add(category + ': ' + message);
    }
  }
  if (messages.has('BUILD FAILED') && ![...messages].some(m => m.startsWith('task='))) {
    messages.add('task=unreported');
  }
  return [...messages].filter(value => !/github_pat_|gh[pousr]_|AKIA|(?:token|secret|password)[_.-]/i.test(value));
}

const temp = process.env.RUNNER_TEMP;
const out = join(temp, 'safe-reports');
mkdirSync(out);
const report = [];
for (const phase of ['build', 'gametest']) {
  const file = join(temp, phase + '.log');
  if (!existsSync(file)) continue;
  const text = readFileSync(file, 'utf8');
  report.push(phase, ...summarize(text));
  if (phase === 'gametest') report.push(...gameTestFailures(text));
}
writeFileSync(join(out, 'diagnostics.log'), report.join('\n') + '\n');
