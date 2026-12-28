'use strict';
// The page "Logs". Uses el, api, status and others from app.js, and names of numbers from stats.js.

const FILTERS = { all: ['Everything', ''], errors: ['Only errors', '&errors=true'], people: ['Without bots', '&bots=false'] };

/** What the page shows: the ID of a website or null for the app, and the filter. Null while another page is open. */
let logView = null;
let log = null;
let reading = false;

function showLog(place) {
  if (!place) { logView = null; return; }
  const [site, filter] = place;
  const known = status.sites.some((one) => one.id === site) ? site : null;
  logView = { site: known, filter: FILTERS[filter] && (known || filter !== 'people') ? filter : 'all' };
  log = null;
  $('log').replaceChildren(el('p', { class: 'muted' }, 'Reading…'));
  const names = { app: 'The app', ...Object.fromEntries(status.sites.map((one) => [one.id, `${one.name} (port ${one.port})`])) };
  const go = (to, by) => { location.hash = `logs/${to}/${by}`; };
  $('log-filters').replaceChildren(
    el('label', { for: 'log-site', class: 'hidden-title' }, 'Log of'),
    select('log-site', known || 'app', names, (event) => go(event.target.value, logView.filter)),
    el('div', { class: 'choice', role: 'group', 'aria-label': 'Filter' }, Object.entries(FILTERS)
      .filter(([name]) => known || name !== 'people')
      .map(([name, [text]]) => el('button', { 'aria-pressed': String(name === logView.filter), onclick: () => go(known || 'app', name) }, text))));
  refreshLog();
}

function logPath(view, more) {
  return `${view.site ? `sites/${view.site}/` : ''}log?limit=100${FILTERS[view.filter][1]}${more}`;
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
    if (error.code >= 400 && error.code !== 401 && logView === asked) $('log').replaceChildren(el('p', { class: 'bad' }, error.message));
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
  $('log').replaceChildren(...[
    off && el('p', { class: 'notice' }, 'Logs of the websites are off.',
      el('button', { onclick: async () => { if (await send('PATCH', 'settings', { siteLogDays: 7 })) route(); } }, 'Switch on')),
    !off && !log.entries.length && el('p', { class: 'muted' }, logView.filter === 'all' ? 'Nothing yet.' : 'Nothing like that.'),
    ...days.map(({ day, entries }) => el('section', {}, el('h2', {}, day === logDay(status.time) ? 'Today' : day),
      el('ul', { class: 'card list log' }, entries.map((entry) => el('li', {},
        el('span', { class: 'small muted' }, logTime(entry.time, { hour: '2-digit', minute: '2-digit', second: '2-digit', hourCycle: 'h23' })),
        entry.request
          ? el('div', {}, el('span', { class: entry.error ? 'bad' : null }, `${entry.request.status}  ${entry.request.path}`), el('div', { class: 'small muted' }, logDetails(entry.request)))
          : el('div', { class: entry.error ? 'bad' : null }, entry.text)))))),
    log.more && el('div', { class: 'row section-end' }, el('button', { 'data-focus': 'log-older', onclick: olderLog }, 'Show older')),
    !off && el('div', { class: 'row section-end' },
      el('p', { class: 'small muted' }, `Kept for ${kept} day${kept === 1 ? '' : 's'}, up to 2 MB.${logView.site ? " It doesn't say who visited." : ''}`),
      el('button', { 'data-focus': 'log-save', onclick: saveLog }, 'Save to a file'),
      el('button', { class: 'danger', 'data-focus': 'log-clear', onclick: clearLog }, 'Delete')),
  ].filter(Boolean));
  if (focused) document.querySelector(`[data-focus="${CSS.escape(focused)}"]`)?.focus();
}

function clearLog() {
  const { site } = logView;
  ask('Delete this log?', 'New entries still go into it.', 'Delete', async () => {
    if (await send('DELETE', site ? `sites/${site}/log` : 'log', undefined, 'Deleted.')) route();
  }, 'danger');
}

/** All of it, whatever the filter. The same lines as in the app and with ldh. */
async function saveLog() {
  const { site } = logView;
  const name = site ? status.sites.find((one) => one.id === site)?.name.replaceAll(' ', '-') : 'app';
  const two = (number) => String(number).padStart(2, '0');
  const lines = [];
  try {
    for (let before = ''; before !== null;) {
      const page = await api('GET', `${site ? `sites/${site}/` : ''}log?limit=1000${before}`);
      for (const { time, text, error, request } of page.entries) {
        const at = new Date(time);
        const when = `${at.getFullYear()}-${two(at.getMonth() + 1)}-${two(at.getDate())} ${two(at.getHours())}:${two(at.getMinutes())}:${two(at.getSeconds())}`;
        lines.push(`${when}  ` + (request
          ? [request.status, `${request.method} ${request.path}`, size(request.bytes), millis(request.ms), request.country, request.bot && 'bot'].filter((part) => part || part === 0).join('  ')
          : (error ? 'PROBLEM  ' : '') + text.replaceAll('\n', '\n    ')));
      }
      before = page.more ? `&before=${page.entries.at(-1).n}` : null;
    }
    download(lines.join('\n') + '\n', 'text/plain', `log-${name}-${new Date().toISOString().slice(0, 10)}.txt`);
  } catch (error) {
    toast(error.message);
  }
}
