// Ships with Baobab; only contributor mode can change it.
// Schedule and Default Schedule say in words when they run.

const MACROS = {
  '@yearly': '0 0 0 1 1 *', '@annually': '0 0 0 1 1 *', '@monthly': '0 0 0 1 * *',
  '@weekly': '0 0 0 * * 0', '@daily': '0 0 0 * * *', '@midnight': '0 0 0 * * *', '@hourly': '0 0 * * * *'
};
const DAYS = ['Sunday', 'Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday'];
const MONTHS = ['January', 'February', 'March', 'April', 'May', 'June', 'July', 'August', 'September', 'October', 'November', 'December'];
const ORDER = ['first', 'second', 'third', 'fourth', 'fifth'];

const pad = number => String(number).padStart(2, '0');
const every = (count, unit) => Number(count) === 1 ? `Every ${unit}` : `Every ${Number(count)} ${unit}s`;
const list = items => items.length < 2 ? items.join('') : `${items.slice(0, -1).join(', ')} and ${items[items.length - 1]}`;
const any = part => part === '*' || part === '?';
const numbers = part => /^\d+(,\d+)*$/.test(part) ? part.split(',').map(Number) : null;
/** The n of "every n": a star or 0 followed by /n. */
const step = part => /^(?:\*|0)\/(\d+)$/.exec(part)?.[1] ?? null;

/** "1-5" or "MON,WED" as names, or null for what cannot be said simply. */
function named(part, names, first) {
  const name = value => {
    const index = /^\d+$/.test(value) ? Number(value) - first
      : names.findIndex(candidate => candidate.slice(0, 3).toUpperCase() === value.toUpperCase());
    return names[index === names.length && first === 0 ? 0 : index];
  };
  const words = part.split(',').map(item => {
    const ends = item.split('-').map(name);
    return ends.length > 2 || ends.some(end => !end) ? null : ends.join(' to ');
  });
  return words.includes(null) ? null : list(words);
}

function timeOf(second, minute, hour) {
  const seconds = numbers(second), minutes = numbers(minute), hours = numbers(hour);
  if (seconds?.length === 1 && minutes && hours) {
    const times = hours.flatMap(h => minutes.map(m => `${pad(h)}:${pad(m)}${seconds[0] ? `:${pad(seconds[0])}` : ''}`));
    return times.length > 6 ? null : { at: list(times) };
  }
  const range = /^(\d+)-(\d+)$/.exec(hour);
  const during = any(hour) ? '' : range ? ` from ${pad(range[1])}:00 to ${pad(range[2])}:59` : hours ? ` in the hour from ${list(hours.map(h => `${pad(h)}:00`))}` : null;
  if (any(minute) || step(minute)) {
    if (during === null) return null;
    if (any(minute) && (any(second) || step(second))) return { repeat: every(step(second) ?? 1, 'second') + during };
    return seconds?.length === 1 ? { repeat: every(step(minute) ?? 1, 'minute') + during } : null;
  }
  if (seconds?.length !== 1 || minutes?.length !== 1) return null;
  const past = minutes[0] ? `, ${minutes[0]} minute${minutes[0] === 1 ? '' : 's'} past the hour` : '';
  if (any(hour) || step(hour)) return { repeat: every(step(hour) ?? 1, 'hour') + past };
  return range ? { repeat: `Every hour from ${pad(range[1])}:${pad(minutes[0])} to ${pad(range[2])}:${pad(minutes[0])}` } : null;
}

function daysOf(day, weekday) {
  if (any(day) && any(weekday)) return '';
  if (any(day)) {
    const nth = /^(\w+)#([1-5])$/.exec(weekday);
    const last = /^(\w+)L$/i.exec(weekday);
    const names = named(nth?.[1] ?? last?.[1] ?? weekday, DAYS, 0);
    if (!names) return null;
    return nth ? `on the ${ORDER[nth[2] - 1]} ${names} of the month` : last ? `on the last ${names} of the month` : names.includes(' to ') ? names : `on ${names}`;
  }
  if (!any(weekday)) return null;
  if (/^L$/i.test(day)) return 'on the last day of the month';
  if (/^LW$/i.test(day)) return 'on the last weekday of the month';
  if (/^\d+-\d+$/.test(day)) return `on days ${day.replace('-', ' to ')} of the month`;
  const days = numbers(day);
  return days ? `on day${days.length > 1 ? 's' : ''} ${list(days)} of the month` : null;
}

/** The schedule in words, or an empty text when it is not one, or too unusual to say in a line. */
function describe(schedule) {
  const text = String(schedule ?? '').trim();
  const parts = (MACROS[text.toLowerCase()] ?? text).split(/\s+/);
  if (parts.length !== 6) return '';
  const [second, minute, hour, day, month, weekday] = parts;
  const time = timeOf(second, minute, hour), days = daysOf(day, weekday);
  const months = any(month) ? '' : named(month, MONTHS, 1);
  if (!time || days === null || months === null) return '';
  const when = [days, months && `in ${months}`].filter(Boolean).join(' ');
  const said = time.at ? `${when ? when[0].toUpperCase() + when.slice(1) : 'Every day'} at ${time.at}` : `${time.repeat}${when ? `, ${when}` : ''}`;
  return `${said} (server time)`;
}

const explain = (frm, fieldname) => frm.set_df_property(fieldname, 'description', describe(frm.get_value(fieldname)));

frm.on('refresh', (_value, frm) => ['schedule', 'default_schedule'].forEach(fieldname => explain(frm, fieldname)));
frm.on('schedule', (_value, frm) => explain(frm, 'schedule'));

// Pause and Resume switch Enabled and save, like clearing the box and pressing Save.
frm.on('refresh', (_value, frm) => {
  if (!frm.metadata?.document_name) return;
  const enabled = Number(frm.get_value('enabled')) === 1;
  frm.add_custom_button(enabled ? 'Pause' : 'Resume', () => {
    frm.set_value('enabled', enabled ? 0 : 1);
  }, enabled ? 'secondary' : 'primary', false);
});
