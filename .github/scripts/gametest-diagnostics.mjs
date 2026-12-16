import { readFileSync, readdirSync } from 'node:fs';

// Only report names and assertion labels already present in the public test sources.
// In particular, never forward exception text, runtime arguments or world positions.
const dir = new URL('../../forge/src/main/java/io/github/villagernations/forge/gametest/', import.meta.url);
const tests = new Set();
const labels = new Set();
for (const file of readdirSync(dir).filter(name => /^\w+GameTests\.java$/.test(name))) {
  const source = readFileSync(new URL(file, dir), 'utf8');
  for (const [, method] of source.matchAll(/@GameTest\([^)]*\)\s+public static void (\w+)\(/g)) {
    tests.add((file.slice(0, -5) + '.' + method).toLowerCase());
  }
  for (const [, label] of source.matchAll(/helper\.(?:assertTrue\([^;]*?,\s*|fail\(\s*)"([A-Za-z][A-Za-z0-9 ,.'():-]{2,119})"\s*(?=\)|\+)/g)) {
    labels.add(label.trim());
  }
}

export function gameTestFailures(text) {
  const failed = new Map();
  for (const line of text.split(/\r?\n/)) {
    const reporter = line.match(/\[minecraft\/LogTestReporter\]:\s+(\w+\.\w+) failed!\s*(.*)$/);
    const summary = line.match(/\[minecraft\/GameTestServer\]:\s+- (\w+\.\w+)\s*$/);
    const name = (reporter ?? summary)?.[1].toLowerCase();
    if (!tests.has(name)) continue;
    const label = reporter && [...labels].find(s => reporter[2] === s || reporter[2].startsWith(s + ' '));
    if (label || !failed.has(name)) failed.set(name, label || 'No recognized assertion label');
  }
  return [...failed].map(([name, label]) => `gametest: ${name} failed! ${label}`);
}
