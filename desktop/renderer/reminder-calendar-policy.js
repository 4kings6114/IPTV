(function (root) {
  'use strict';

  function escapeText(value) {
    return String(value == null ? '' : value)
      .replace(/\\/g, '\\\\')
      .replace(/\r\n|\r|\n/g, '\\n')
      .replace(/,/g, '\\,')
      .replace(/;/g, '\\;');
  }

  const ALLOWED_LEAD_SECONDS = Object.freeze([30, 60, 300, 600, 900, 1800]);
  const ALLOWED_SNOOZE_MINUTES = Object.freeze([5, 10, 15]);

  function normalizeReminderLeadSeconds(value) {
    const number = Number(value);
    return ALLOWED_LEAD_SECONDS.includes(number) ? number : 30;
  }

  function normalizeReminderSnoozeMinutes(value) {
    const number = Number(value);
    return ALLOWED_SNOOZE_MINUTES.includes(number) ? number : 5;
  }

  function snoozeReminder(reminder, minutes, now = Date.now()) {
    if (!reminder || typeof reminder !== 'object' || Array.isArray(reminder)) return null;
    const currentTime = Number(now);
    if (!Number.isFinite(currentTime) || currentTime < 0) return null;
    const duration = normalizeReminderSnoozeMinutes(minutes) * 60000;
    return { ...reminder, _fired: false, snoozedUntilMs: currentTime + duration };
  }

  function reminderSnoozeState(reminder, now = Date.now(), graceMs = 120000) {
    const until = Number(reminder && reminder.snoozedUntilMs);
    const currentTime = Number(now);
    if (!Number.isFinite(until) || until <= 0 || !Number.isFinite(currentTime)) return 'none';
    if (currentTime < until) return 'waiting';
    return currentTime <= until + Math.max(0, Number(graceMs) || 0) ? 'due' : 'expired';
  }

  function utcTimestamp(value) {
    const time = Number(value);
    if (!Number.isFinite(time) || time < 0 || time > 8640000000000000) return '';
    const date = new Date(time);
    if (!Number.isFinite(date.getTime())) return '';
    return date.toISOString().replace(/[-:]/g, '').replace(/\.\d{3}Z$/, 'Z');
  }

  function utf8Length(character) {
    const code = character.codePointAt(0);
    if (code <= 0x7f) return 1;
    if (code <= 0x7ff) return 2;
    if (code <= 0xffff) return 3;
    return 4;
  }

  function foldLine(line, maxOctets = 75) {
    let output = '';
    let octets = 0;
    for (const character of String(line)) {
      const size = utf8Length(character);
      if (octets + size > maxOctets) {
        output += '\r\n ';
        octets = 1;
      }
      output += character;
      octets += size;
    }
    return output;
  }

  function stableUid(value) {
    const text = String(value || 'reminder');
    let first = 2166136261;
    let second = 2246822519;
    for (let i = 0; i < text.length; i += 1) {
      const code = text.charCodeAt(i);
      first = Math.imul(first ^ code, 16777619) >>> 0;
      second = Math.imul(second ^ (code + i), 3266489917) >>> 0;
    }
    return `${first.toString(16)}${second.toString(16)}`;
  }

  function buildReminderCalendar(reminders, options = {}) {
    const items = Array.isArray(reminders) ? reminders.slice(0, 2000) : [];
    const stamp = utcTimestamp(options.nowMs == null ? Date.now() : options.nowMs);
    if (!stamp) return { text: '', count: 0 };
    const leadSeconds = normalizeReminderLeadSeconds(options.leadSeconds == null ? 300 : options.leadSeconds);
    const alarmTrigger = leadSeconds < 60 ? `-PT${leadSeconds}S` : `-PT${leadSeconds / 60}M`;
    const lines = [
      'BEGIN:VCALENDAR',
      'VERSION:2.0',
      'PRODID:-//4Kings TV//Desktop reminders//EN',
      'CALSCALE:GREGORIAN',
      'METHOD:PUBLISH',
    ];
    let count = 0;
    for (const reminder of items) {
      if (!reminder || typeof reminder !== 'object') continue;
      const start = utcTimestamp(reminder.startMs);
      const end = utcTimestamp(reminder.stopMs);
      if (!start || !end || Number(reminder.stopMs) <= Number(reminder.startMs)) continue;
      const title = escapeText(reminder.title || 'Programme reminder');
      const channel = escapeText(reminder.channelName || '');
      const uid = stableUid(reminder.id || `${reminder.channelKey || ''}|${reminder.startMs}|${reminder.title || ''}`);
      lines.push(
        'BEGIN:VEVENT',
        `UID:${uid}@4kings.tv`,
        `DTSTAMP:${stamp}`,
        `DTSTART:${start}`,
        `DTEND:${end}`,
        `SUMMARY:${title}`,
        `DESCRIPTION:${escapeText(channel ? `Channel: ${reminder.channelName}` : '')}`,
        'BEGIN:VALARM',
        'ACTION:DISPLAY',
        `DESCRIPTION:${title}`,
        `TRIGGER:${alarmTrigger}`,
        'END:VALARM',
        'END:VEVENT',
      );
      count += 1;
    }
    if (!count) return { text: '', count: 0 };
    lines.push('END:VCALENDAR');
    return { text: `${lines.map(line => foldLine(line)).join('\r\n')}\r\n`, count };
  }

  const api = Object.freeze({ ALLOWED_LEAD_SECONDS, ALLOWED_SNOOZE_MINUTES, normalizeReminderLeadSeconds, normalizeReminderSnoozeMinutes, snoozeReminder, reminderSnoozeState, escapeText, utcTimestamp, foldLine, buildReminderCalendar });
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  root.ReminderCalendarPolicy = api;
})(typeof window !== 'undefined' ? window : globalThis);
