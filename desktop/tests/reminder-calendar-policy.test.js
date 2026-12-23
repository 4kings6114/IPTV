const test = require('node:test');
const assert = require('node:assert/strict');
const policy = require('../renderer/reminder-calendar-policy');

test('calendar export creates UTC events with escaped text and a five-minute alarm', () => {
  const result = policy.buildReminderCalendar([{
    id: 'reminder-1',
    title: 'Film, Vol. 2; Director\\s Cut\nPart 2',
    channelName: 'Cinema, HD',
    startMs: Date.UTC(2026, 0, 2, 3, 4, 5),
    stopMs: Date.UTC(2026, 0, 2, 4, 5, 6),
  }], { nowMs: Date.UTC(2025, 11, 1, 0, 0, 0) });
  assert.equal(result.count, 1);
  assert.ok(result.text.startsWith('BEGIN:VCALENDAR\r\nVERSION:2.0\r\n'));
  assert.match(result.text, /DTSTAMP:20251201T000000Z/);
  assert.match(result.text, /DTSTART:20260102T030405Z/);
  assert.match(result.text, /DTEND:20260102T040506Z/);
  assert.match(result.text, /SUMMARY:Film\\, Vol\. 2\\; Director\\\\s Cut\\nPart 2/);
  assert.match(result.text, /DESCRIPTION:Channel: Cinema\\, HD/);
  assert.match(result.text, /TRIGGER:-PT5M/);
  assert.ok(result.text.endsWith('END:VCALENDAR\r\n'));
});

test('reminder lead time is restricted to supported choices and drives calendar alarms', () => {
  assert.equal(policy.normalizeReminderLeadSeconds(30), 30);
  assert.equal(policy.normalizeReminderLeadSeconds(600), 600);
  assert.equal(policy.normalizeReminderLeadSeconds(45), 30);
  const result = policy.buildReminderCalendar([{
    id: 'lead-test', title: 'Programme', startMs: 1000, stopMs: 2000,
  }], { nowMs: 500, leadSeconds: 60 });
  assert.match(result.text, /TRIGGER:-PT1M/);
});

test('reminder snooze duration is restricted and due-state has a bounded wake grace period', () => {
  assert.deepEqual(policy.ALLOWED_SNOOZE_MINUTES, [5, 10, 15]);
  assert.equal(policy.normalizeReminderSnoozeMinutes(10), 10);
  assert.equal(policy.normalizeReminderSnoozeMinutes(3), 5);
  const reminder = policy.snoozeReminder({ id: 'r1', _fired: true }, 10, 1000);
  assert.equal(reminder._fired, false);
  assert.equal(reminder.snoozedUntilMs, 601000);
  assert.equal(policy.reminderSnoozeState(reminder, 600999), 'waiting');
  assert.equal(policy.reminderSnoozeState(reminder, 601000), 'due');
  assert.equal(policy.reminderSnoozeState(reminder, 721001), 'expired');
  assert.equal(policy.snoozeReminder(null, 5, 1000), null);
});

test('calendar export skips malformed reminders and folds UTF-8 lines at 75 octets', () => {
  const result = policy.buildReminderCalendar([
    { id: 'bad', title: 'Bad', startMs: 2, stopMs: 1 },
    { id: 'long', title: '映画'.repeat(60), channelName: 'Канал '.repeat(30), startMs: 10, stopMs: 20 },
  ], { nowMs: 1 });
  assert.equal(result.count, 1);
  for (const line of result.text.split('\r\n')) {
    if (line) assert.ok(Buffer.byteLength(line, 'utf8') <= 75, `overlong calendar line: ${line}`);
  }
  assert.ok(result.text.includes('\r\n '));
});

test('calendar export returns no file when all reminders are invalid or absent', () => {
  assert.deepEqual(policy.buildReminderCalendar([], { nowMs: 100 }), { text: '', count: 0 });
  assert.deepEqual(policy.buildReminderCalendar([{ startMs: 0, stopMs: 0 }], { nowMs: 100 }), { text: '', count: 0 });
});
