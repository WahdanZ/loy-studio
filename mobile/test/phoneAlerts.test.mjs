import { test } from 'node:test';
import assert from 'node:assert/strict';
import { reminderTimes } from '../phoneAlerts.js';

const hm = (list) => list.map((t) => `${String(t.hour).padStart(2, '0')}:${String(t.minute).padStart(2, '0')}`);

test('reminderTimes: every hour from 09:00 to 18:00 starts one step after the start', () => {
  assert.deepEqual(hm(reminderTimes('09:00', '18:00', 60)), ['10:00', '11:00', '12:00', '13:00', '14:00', '15:00', '16:00', '17:00', '18:00']);
});

test('reminderTimes: odd steps, a window past midnight, and bad input', () => {
  assert.deepEqual(hm(reminderTimes('09:15', '11:00', 45)), ['10:00', '10:45']);
  assert.deepEqual(hm(reminderTimes('22:00', '01:00', 60)), ['23:00', '00:00', '01:00']);
  assert.deepEqual(reminderTimes('9am', '18:00', 60), []);
  assert.equal(reminderTimes('00:00', '23:59', 1).length, 60, 'capped (iOS keeps at most 64 pending)');
  assert.equal(reminderTimes('09:00', '10:00', 5).length, 4, 'at least 15 minutes apart');
});
