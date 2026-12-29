'use strict';
// The log of LazyDroidHost or of one website. Uses the parts from app.js, and names of numbers from stats.js.

const FILTERS = { all: ['Everything', ''], errors: ['Only errors', '&errors=true'], people: ['Without bots', '&bots=false'], printed: ['Printed by the program', ''] };

/** What the page shows: the ID of a website or null for the app, and the filter. Null while another page is open. */
let logView = null;
let log = null;
let reading = false;

function showLog(visible) {
  if (!visible) { logView = null; return; }
  const site = place.site || null;
  // What a program prints is another log, but nobody needs to know that.
  const fits = (name) => Object.hasOwn(FILTERS, name) && (site || name !== 'people') && (siteOf(site)?.program || name !== 'printed');
  logView = { site, filter: fits(place.rest) ? place.rest : 'all' };
  log = null;
  const go = (filter) => (site ? goTo('websites', site, 'log', filter) : goTo('logs', filter));
  const chips = choices('chips', 'Filter', Object.fromEntries(Object.entries(FILTERS).filter(([name]) => fits(name)).map(([name, [text]]) => [name, text])), logView.filter, go);
  show([chips, el('p', { class: 'muted' }, 'Reading\u2026')], { list: true });
  logView.chips = chips;
  refreshLog();
}

const logOf = (view) => (!view.site ? 'log' : `sites/${view.site}/${view.filter === 'printed' ? 'output' : 'log'}`);

function logPath(view, more) {
  return `${logOf(view)}?limit=100${FILTERS[view.filter][1]}${more}`;
}

async function refreshLog() {
  // New entries on top would push away what somebody reads further down.
  if (!logView || reading === logView || (log && window.scrollY > 200)) return;
  const asked = logView;
  reading = asked;
  try {
    const newest = log?.entries[0]?.n || 0;
    const fresh = await api('GET', logPath(asked, `&after=${newest}`));
    if (logView !== asked) return;
    const first = !log;
    // More new ones than fit: start over, or there would be a hole.
    if (first || !log.entries.length || fresh.more) log = fresh;
    else log.entries.unshift(...fresh.entries);
    if (first || fresh.entries.length) drawLog();
  } catch (error) {
    // The page's own refresh takes care of a phone that doesn't answer, or a key that changed.
    if (error.code >= 400 && error.code !== 401 && logView === asked) show([asked.chips, wrong(error.message)], { list: true });
  } finally {
    if (reading === asked) reading = false;
  }
}

async function olderLog() {
  const asked = logView;
  try {
    const older = await api('GET', logPath(asked, `&before=${log.entries.at(-1).n}`));
    if (logView !== asked) return;
    log = { entries: [...log.entries, ...older.entries], more: older.more };
    drawLog();
  } catch (error) {
    toast(error.message);
  }
}

const logTime = (time, format) => new Date(time).toLocaleString('en-US', format);
const logDay = (time) => logTime(time, { weekday: 'long', month: 'short', day: 'numeric' });

function logDetails(request) {
  return [request.method, size(request.bytes), millis(request.ms), request.country && countryName(request.country), request.bot && 'bot'].filter(Boolean).join(', ');
}

function drawLog() {
  const { settings } = status;
  const focused = document.activeElement?.dataset?.focus;
  const days = [];
  for (const entry of log.entries) {
    const day = logDay(entry.time);
    if (days.at(-1)?.day !== day) days.push({ day, entries: [] });
    days.at(-1).entries.push(entry);
  }
  const off = logView.site && settings.siteLogDays === 0;
  const kept = logView.site ? settings.siteLogDays : settings.appLogDays;
  show([
    logView.chips,
    off && card('Logs of the websites are off', 'log', el('div', { class: 'row' },
      button('Switch on', 'start', async () => { if (await send('PATCH', 'settings', { siteLogDays: 7 })) route(); }))),
    !off && !log.entries.length && el('p', { class: 'muted' }, logView.filter === 'all' ? 'Nothing yet.' : 'Nothing like that.'),
    days.map(({ day, entries }) => el('section', { class: 'stack' }, el('h2', {}, day === logDay(status.time) ? 'Today' : day),
      el('ul', { class: 'card log' }, entries.map((entry) => el('li', {},
        el('div', { class: entry.error ? 'bad' : null }, entry.request ? `${entry.request.status}  ${entry.request.path}` : entry.text),
        el('div', { class: 'small muted' }, [logTime(entry.time, { hour: '2-digit', minute: '2-digit', second: '2-digit', hourCycle: 'h23' }), entry.request && logDetails(entry.request)].filter(Boolean).join(', '))))))),
    log.more && el('div', { class: 'row' }, button('Show older', null, olderLog, { focus: 'log-older' })),
    !off && el('div', { class: 'stack' },
      muted(`Kept for ${kept} day${kept === 1 ? '' : 's'}, up to 2 MB.${!logView.site ? '' : logView.filter === 'printed' ? ' What is in it is up to the web app.' : " It doesn't say who visited."}`),
      el('div', { class: 'row' }, button('Save to a file', 'save', saveLog, { focus: 'log-save' }), button('Delete', null, clearLog, { kind: 'danger', focus: 'log-clear' }))),
  ], { list: true });
  refocus(focused);
}

function clearLog() {
  const path = logOf(logView);
  ask('Delete this log?', 'New entries still go into it.', 'Delete', async () => {
    if (await send('DELETE', path, undefined, 'Deleted.')) route();
  }, 'danger');
}

/** All of this log, whatever the filter. The same lines as in the app and with ldh. */
async function saveLog() {
  const { site, filter } = logView;
  const path = logOf(logView);
  const name = site ? status.sites.find((one) => one.id === site)?.name.replaceAll(' ', '-') : 'app';
  const two = (number) => String(number).padStart(2, '0');
  const lines = [];
  try {
    for (let before = ''; before !== null;) {
      const page = await api('GET', `${path}?limit=1000${before}`);
      for (const { time, text, error, request } of page.entries) {
        const at = new Date(time);
        const when = `${at.getFullYear()}-${two(at.getMonth() + 1)}-${two(at.getDate())} ${two(at.getHours())}:${two(at.getMinutes())}:${two(at.getSeconds())}`;
        lines.push(`${when}  ` + (request
          ? [request.status, `${request.method} ${request.path}`, size(request.bytes), millis(request.ms), request.country, request.bot && 'bot'].filter((part) => part || part === 0).join('  ')
          : (error ? 'PROBLEM  ' : '') + text.replaceAll('\n', '\n    ')));
      }
      before = page.more ? `&before=${page.entries.at(-1).n}` : null;
    }
    download(lines.join('\n') + '\n', 'text/plain', `${filter === 'printed' ? 'output' : 'log'}-${name}-${new Date().toISOString().slice(0, 10)}.txt`);
  } catch (error) {
    toast(error.message);
  }
}
