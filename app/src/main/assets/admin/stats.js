'use strict';
// The page "Statistics". Uses el, api, status and others from app.js.

const RANGES = { '24h': '24 hours', '7d': '7 days', '30d': '30 days', '12m': '12 months' };
const METRICS = { visitors: ['Visitors', count], views: ['Page views', count], requests: ['Requests', count], bytes: ['Data sent', size] };

/** What the page shows: the ID of a website or null for all, and the time. Null while another page is open. */
let view = null;
let stats = null;
let metric = 'visitors';
let load = 'cpuPercent';
let drawn = '';

// Numbers as people read them

function short(value) {
  return value < 99.95 ? value.toFixed(1).replace(/\.0$/, '') : String(Math.round(value));
}

function count(value) {
  if (value < 1e4) return value.toLocaleString('en-US');
  return value < 1e6 ? short(value / 1e3) + 'K' : short(value / 1e6) + 'M';
}

function size(value) {
  if (value < 1e3) return `${Math.round(value)} B`;
  if (value < 1e6) return short(value / 1e3) + ' kB';
  return value < 1e9 ? short(value / 1e6) + ' MB' : short(value / 1e9) + ' GB';
}

function percent(value) {
  if (value <= 0) return '0%';
  if (value < 0.1) return '<0.1%';
  return value < 10 ? short(value) + '%' : Math.round(value) + '%';
}

function millis(value) {
  if (value == null) return '–';
  if (value < 1) return '<1 ms';
  return value < 1000 ? `${Math.round(value)} ms` : `${(value / 1000).toFixed(1)} s`;
}

function many(value, one) {
  return `${count(value)} ${one}${value === 1 ? '' : 's'}`;
}

/** By the clock of this browser. */
function sliceName(range, time, long) {
  const format = {
    '24h': long ? { weekday: 'short', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' } : { hour: '2-digit', minute: '2-digit', hourCycle: 'h23' },
    '7d': long ? { weekday: 'short', month: 'short', day: 'numeric' } : { weekday: 'short' },
    '30d': long ? { weekday: 'short', month: 'short', day: 'numeric' } : { month: 'short', day: 'numeric' },
    '12m': long ? { month: 'long', year: 'numeric' } : { month: 'short' },
  }[range];
  return new Date(time).toLocaleString('en-US', format);
}

function countryName(code) {
  try { return new Intl.DisplayNames(['en'], { type: 'region' }).of(code); } catch { return code; }
}

// Opening the page, and keeping it up to date

function showStats(place) {
  if (!place) { view = null; return; }
  const [site, range] = place;
  view = { site: status.sites.some((one) => one.id === site) ? site : null, range: RANGES[range] ? range : '24h' };
  drawFilters();
  $('stats').classList.toggle('old', !!stats);
  refreshStats();
}

async function refreshStats() {
  if (!view) return;
  const asked = view;
  let fresh;
  try {
    fresh = await api('GET', `${asked.site ? `sites/${asked.site}/` : ''}stats?range=${asked.range}`);
  } catch (error) {
    // The page's own refresh takes care of a phone that doesn't answer, or a key that changed.
    if (error.code >= 400 && error.code !== 401 && view === asked) $('stats').replaceChildren(el('p', { class: 'bad' }, error.message));
    return;
  }
  if (view !== asked) return;
  stats = fresh;
  $('stats').classList.remove('old');
  drawStats();
}

function go(site, range) {
  location.hash = `statistics/${site || 'all'}/${range}`;
}

function drawFilters() {
  const names = { all: 'All websites', ...Object.fromEntries(status.sites.map((site) => [site.id, `${site.name} (port ${site.port})`])) };
  $('filters').replaceChildren(
    el('div', { class: 'choice', role: 'group', 'aria-label': 'Time' }, Object.entries(RANGES).map(([range, name]) =>
      el('button', { 'aria-pressed': String(range === view.range), onclick: () => go(view.site, range) }, name))),
    el('label', { for: 'stats-site', class: 'hidden-title' }, 'Website'),
    select('stats-site', view.site || 'all', names, (event) => go(event.target.value === 'all' ? null : event.target.value, view.range)));
}

function drawStats() {
  const { usage } = status;
  // Nothing new: leave alone what somebody is reading, selecting or pointing at.
  const now = JSON.stringify([stats, metric, load, usage && !view.site ? Math.floor(Date.now() / 5000) : 0, status.settings.statistics]);
  if (now === drawn || $('stats').querySelector('.chart:hover')) return;
  drawn = now;
  const focused = document.activeElement?.dataset?.focus;
  const opened = new Set([...$('stats').querySelectorAll('details[open]')].map((one) => one.dataset.name));
  const all = !stats.site;
  $('stats').replaceChildren(...[
    !status.settings.statistics && el('p', { class: 'notice' }, 'Statistics are off, so nothing new is counted.',
      el('button', { 'data-focus': 'stats-on', onclick: () => send('PATCH', 'settings', { statistics: true }) }, 'Switch on')),
    trafficCard(opened),
    all && stats.sites.length > 1 && sitesTable(),
    el('div', { class: 'two' },
      answersCard(),
      !all && topCard('Pages', 'Opened most often', stats.pages),
      !all && topCard('Not found', "People asked for these, but they don't exist", stats.missing),
      topCard('Links from', 'Websites that led people here', stats.referrers),
      topCard('Countries', 'Known only for visits through Cloudflare', stats.countries, countryName),
      !all && usage && siteUsageCard(usage)),
    all && usage && usageCard(usage),
    all && loadCard(opened),
    el('div', { class: 'row section-end' },
      el('p', { class: 'small muted' }, 'Counted on the phone, while the server runs. No addresses of visitors are stored.'),
      el('button', { class: 'danger', 'data-focus': 'stats-clear', onclick: clearStats }, 'Start from zero')),
  ].filter(Boolean));
  if (focused) document.querySelector(`[data-focus="${CSS.escape(focused)}"]`)?.focus();
}

function clearStats() {
  const { site } = view;
  ask('Delete these numbers?', site ? 'Those of this website, for the whole time.' : 'Those of all websites and of the app, for the whole time.', 'Delete',
    () => send('DELETE', site ? `sites/${site}/stats` : 'stats', undefined, 'Deleted.'), 'danger');
}

// Cards

function trafficCard(opened) {
  const { total, range } = stats;
  const [title, format] = METRICS[metric];
  return el('div', { class: 'card' },
    el('h2', {}, 'Traffic'),
    // Each number is also the button that shows it in the chart.
    el('div', { class: 'metrics', role: 'group', 'aria-label': 'Shown in the chart' }, Object.entries(METRICS).map(([name, [text, show]]) =>
      el('button', { 'aria-pressed': String(name === metric), 'data-focus': 'metric-' + name, onclick: () => { metric = name; drawStats(); } },
        el('span', {}, text), el('strong', {}, show(total[name]))))),
    chart(title, stats.series.map((point) => ({ time: point.time, value: point[metric] })), range, format, true, opened),
    total.bots > 0 && el('p', { class: 'small muted' }, `${many(total.bots, 'request')} came from bots. Visitors and page views are without them.`));
}

function table(head, rows) {
  return el('div', { class: 'wide' }, el('table', { class: head.length > 2 ? 'many' : null },
    head.some(Boolean) && el('thead', {}, el('tr', {}, head.map((name) => el('th', { scope: 'col' }, name)))),
    el('tbody', {}, rows.map((row) => el('tr', {}, row.map((cell) => el('td', {}, cell)))))));
}

function sitesTable() {
  return el('div', { class: 'card' }, el('h2', {}, 'By website'),
    table(['Website', 'Visitors', 'Page views', 'Requests', 'Data sent', 'Errors'], stats.sites.map(({ id, name, total }) => [
      el('a', { href: `#statistics/${id}/${stats.range}` }, name),
      count(total.visitors), count(total.views), count(total.requests), size(total.bytes), count(total.errors)])));
}

function answersCard() {
  const { total } = stats;
  const errors = stats.statuses.filter((status) => status.name >= '400').map((status) => `${status.name}: ${count(status.count)}`).join(', ');
  return el('div', { class: 'card' }, el('h2', {}, 'Speed and errors'), table(['', ''], [
    [['Typical answer', el('div', { class: 'small muted' }, 'Half of them were faster')], millis(total.medianMs)],
    [['Slow answer', el('div', { class: 'small muted' }, 'Only 1 in 20 took longer')], millis(total.slowMs)],
    [['Errors', errors && el('div', { class: 'small muted' }, errors)], count(total.errors)],
  ].map(([name, number]) => [el('div', {}, name), number])));
}

function topCard(title, detail, entries, name = (text) => text) {
  if (!entries.length) return null;
  return el('div', { class: 'card' }, el('div', {}, el('h2', {}, title), el('p', { class: 'small muted' }, detail)),
    table(['', ''], entries.map((entry) => [name(entry.name), count(entry.count)])));
}

const dash = (value, format) => (value == null ? '–' : format(value));

function usageCard(usage) {
  const names = Object.fromEntries(status.sites.map((site) => [site.id, site.name]));
  const name = (part) => ({ site: names[part.site] || 'Website', domain: 'Tunnel of your own domain', admin: 'Admin page' }[part.kind] || 'Shared by all');
  return el('div', { class: 'card' }, el('h2', {}, 'What the app needs right now'),
    table(['', 'Processor', 'Memory', 'Storage'], [
      ...usage.parts.map((part) => [name(part), dash(part.cpuPercent, percent), dash(part.memoryBytes, size), dash(part.diskBytes, size)]),
      [el('strong', {}, 'All together'), percent(usage.cpuPercent), size(usage.memoryBytes), size(usage.diskBytes)],
      ['Free on the phone', '', `${size(usage.phoneFreeMemoryBytes)} of ${size(usage.phoneMemoryBytes)}`, `${size(usage.phoneFreeDiskBytes)} of ${size(usage.phoneDiskBytes)}`],
    ]),
    el('p', { class: 'small muted' }, `The processor counts for all ${usage.cores} cores together. One program serves all websites. Its memory, and the work that can't be told apart, is under "Shared by all". A website only has memory of its own for its temporary address, or if it has a program.`));
}

function siteUsageCard(usage) {
  const part = usage.parts.find((one) => one.kind === 'site' && one.site === stats.site);
  if (!part) return null;
  return el('div', { class: 'card' }, el('h2', {}, 'What it needs'), table(['', ''], [
    ['Processor, right now', percent(part.cpuPercent || 0)],
    ['Processor, in the time above', millis(stats.total.cpuMs)],
    ...(part.memoryBytes == null ? [] : [['Memory, for its temporary address and program', size(part.memoryBytes)]]),
    ['Storage, all versions', size(part.diskBytes || 0)],
  ]));
}

function loadCard(opened) {
  const choice = (name, text) => el('button', { 'aria-pressed': String(load === name), 'data-focus': 'load-' + name, onclick: () => { load = name; drawStats(); } }, text);
  return el('div', { class: 'card' }, el('h2', {}, 'The app over time'),
    el('div', {}, el('div', { class: 'choice', role: 'group', 'aria-label': 'Shown in the chart' }, choice('cpuPercent', 'Processor'), choice('memoryBytes', 'Memory'))),
    chart(load === 'cpuPercent' ? 'Processor' : 'Memory', stats.load.map((point) => ({ time: point.time, value: point[load] })), stats.range,
      load === 'cpuPercent' ? percent : size, false, opened));
}

// Charts

function axisEnd(largest, whole) {
  if (largest <= 0) return whole ? 2 : 1;
  const unit = 10 ** Math.floor(Math.log10(largest));
  const end = [1, 2, 5, 10].find((step) => step * unit >= largest * 0.999999) * unit;
  return whole ? Math.max(2, Math.ceil(end / 2) * 2) : end;
}

function svg(tag, attributes, ...children) {
  const element = document.createElementNS('http://www.w3.org/2000/svg', tag);
  for (const [name, value] of Object.entries(attributes)) {
    if (name.startsWith('on')) element.addEventListener(name.slice(2), value);
    else element.setAttribute(name, value);
  }
  element.append(...children);
  return element;
}

/** Columns over time. Pointing at one shows its number, and so do the arrow keys. The same numbers are there as a table. */
function chart(title, points, range, format, whole, opened) {
  const width = Math.max(260, Math.min($('stats').clientWidth || 900, 928) - 42);
  const [height, left, bottom, top] = [220, 58, 196, 10];
  const largest = Math.max(0, ...points.map((point) => point.value || 0));
  const end = axisEnd(largest, whole);
  const slot = (width - left) / (points.length || 1);
  const bar = Math.min(24, Math.max(1, slot - 2));
  const every = Math.max(1, Math.ceil(52 / slot));
  const tip = el('div', { class: 'tip', hidden: true });
  const show = (i) => {
    const point = points[i];
    tip.replaceChildren(el('strong', {}, point.value == null ? 'Not measured' : format(point.value)), sliceName(range, point.time, true));
    tip.hidden = false;
    // Set from here, because the page's rules forbid styles in the markup.
    const x = left + slot * (i + 0.5);
    tip.style.left = `${Math.min(Math.max(0, x - tip.offsetWidth / 2), width - tip.offsetWidth)}px`;
  };
  const hide = () => { tip.hidden = true; };
  let at = points.length - 1;
  const keys = (event) => {
    const step = { ArrowLeft: -1, ArrowRight: 1 }[event.key];
    if (!step) return;
    event.preventDefault();
    at = Math.min(Math.max(0, at + step), points.length - 1);
    show(at);
  };
  const most = points.reduce((best, point) => (point.value > (best?.value || 0) ? point : best), null);
  const summary = `${title}, ${RANGES[range]}. ${most ? `Most: ${format(most.value)}, ${sliceName(range, most.time, true)}.` : 'Nothing yet.'}`;

  const picture = svg('svg', { viewBox: `0 0 ${width} ${height}`, role: 'img', 'aria-label': summary, tabindex: 0, onkeydown: keys, onfocus: () => points.length && show(at), onblur: hide });
  [end, end / 2, 0].forEach((value, i) => {
    const y = top + (bottom - top) * i / 2;
    picture.append(svg('line', { x1: left, x2: width, y1: y, y2: y }), svg('text', { x: left - 8, y: y + 4, 'text-anchor': 'end' }, format(value)));
  });
  points.forEach((point, i) => {
    const x = left + slot * i + (slot - bar) / 2;
    const tall = point.value > 0 ? Math.max(2, (bottom - top) * point.value / end) : 0;
    const round = Math.min(4, bar / 2, tall);
    const group = svg('g', { onpointerenter: () => show(i), onpointerleave: hide });
    if (tall) {
      group.append(svg('path', { d: `M${x},${bottom} v${round - tall} q0,${-round} ${round},${-round} h${bar - 2 * round} q${round},0 ${round},${round} v${tall - round} z` }));
    }
    group.append(svg('rect', {
      class: 'hit', x: left + slot * i, y: 0, width: slot, height: bottom,
    }));
    picture.append(group);
    if ((points.length - 1 - i) % every === 0) {
      const middle = left + slot * (i + 0.5);
      picture.append(svg('text', { x: Math.min(middle, width - 18), y: height - 6, 'text-anchor': 'middle' }, sliceName(range, point.time, false)));
    }
  });
  return el('div', {},
    el('div', { class: 'chart' }, picture, tip),
    largest <= 0 && el('p', { class: 'muted' }, 'Nothing yet.'),
    el('details', { 'data-name': title, open: opened.has(title) }, el('summary', {}, 'Show numbers'),
      table(['Time', title], [...points].reverse().map((point) => [sliceName(range, point.time, true), point.value == null ? '–' : format(point.value)]))));
}

let resized = 0;
window.addEventListener('resize', () => {
  clearTimeout(resized);
  resized = setTimeout(() => { if (view && stats) { drawn = ''; drawStats(); } }, 200);
});
