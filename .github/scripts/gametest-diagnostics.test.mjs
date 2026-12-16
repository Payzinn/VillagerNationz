import assert from 'node:assert/strict';
import { gameTestFailures } from './gametest-diagnostics.mjs';

const reporter = '[12:34:56] [Server thread/ERROR] [minecraft/LogTestReporter]: ';
const summary = '[12:34:56] [Server thread/INFO] [minecraft/GameTestServer]:    - ';
const log = [
  reporter + 'populationgametests.occupiedbedsandformation failed! Village not founded',
  reporter + 'populationgametests.survivingfounder failed! Unexpected census private-data',
  reporter + 'populationgametests.crowdedbells failed! Queue sizes: 5 bells, 75 NPCs',
  reporter + 'bootstrapgametests.territorymigration failed! arbitrary exception with world data',
  reporter + 'untrusted.somevalue failed! unrelated',
  summary + 'populationgametests.occupiedbedsandformation',
  summary + 'bootstrapgametests.partialvillage',
];
assert.deepEqual(gameTestFailures(log.join('\r\n')), [
  'gametest: populationgametests.occupiedbedsandformation failed! Village not founded',
  'gametest: populationgametests.survivingfounder failed! Unexpected census',
  'gametest: populationgametests.crowdedbells failed! Queue sizes:',
  'gametest: bootstrapgametests.territorymigration failed! No recognized assertion label',
  'gametest: bootstrapgametests.partialvillage failed! No recognized assertion label',
]);
assert.deepEqual(gameTestFailures('All 17 required tests passed :)'), []);
