'use strict';
// The statistics of all websites or of one, and the charts, which other pages use too. Uses the parts from app.js.

const RANGES = { '24h': '24 hours', '7d': '7 days', '30d': '30 days', '12m': '12 months' };
const METRICS = { visitors: ['Visitors', count, 'people'], views: ['Page views', count, 'page'], requests: ['Requests', count, 'requests'], bytes: ['Data sent', size, 'download'] };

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

/** Two letters as a flag. Some computers only show the letters. */
const flag = (code) => (/^[A-Z]{2}$/.test(code) ? String.fromCodePoint(...[...code].map((one) => 0x1f1a5 + one.charCodeAt(0))) + ' ' : '');

// Opening the page, and keeping it up to date

function showStats(visible) {
  drawn = '';
  if (!visible) { view = null; return; }
  const before = view;
  view = { site: place.site || null, range: Object.hasOwn(RANGES, place.rest) ? place.rest : '24h' };
  const go = (range) => (view.site ? goTo('websites', view.site, 'statistics', range) : goTo('statistics', range));
  $('filters').replaceChildren(choices('segments', 'Time', RANGES, view.range, go));
  if (before && stats && stats.site === view.site) {
    // The old numbers stay until the new ones are there, only paler.
    $('view').classList.add('old');
  } else {
    stats = null;
    show([el('p', { class: 'muted' }, 'Adding up\u2026')], { list: true });
  }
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
    if (error.code >= 400 && error.code !== 401 && view === asked) show([wrong(error.message)], { list: true });
    return;
  }
  if (view !== asked) return;
  stats = fresh;
  drawHead();
  drawStats();
}

function statsHeadline() {
  return stats && !stats.site ? `${many(stats.total.visitors, 'visitor')} in the last ${RANGES[stats.range]}` : 'Adding up\u2026';
}

function drawStats(force) {
  const { usage } = status;
  // Nothing new: leave alone what somebody is reading, selecting or pointing at.
  const now = JSON.stringify([stats, metric, load, usage && !view.site ? Math.floor(Date.now() / 5000) : 0, status.settings.statistics, silent]);
  if (!force && drawn && (now === drawn || $('view').querySelector('.chart:hover'))) return;
  drawn = now;
  const focused = document.activeElement?.dataset?.focus;
  const opened = new Set([...$('view').querySelectorAll('details[open]')].map((one) => one.dataset.name));
  const all = !stats.site;
  show([
    !status.settings.statistics && card('Statistics are off', 'statistics', el('p', { class: 'muted' }, 'Nothing new is counted. The numbers from before are still here.'),
      el('div', { class: 'row' }, button('Switch on', 'start', () => send('PATCH', 'settings', { statistics: true })))),
    trafficCard(opened),
    all && stats.sites.length > 1 && sitesCard(opened),
    answersCard(),
    !all && [rankCard('Pages', 'page', 'Opened most often', stats.pages, opened),
      rankCard('Not found', 'warning', "People asked for these, but they don't exist", stats.missing, opened)],
    rankCard('Links from', 'link', 'Websites that led people here', stats.referrers, opened),
    rankCard('Countries', 'country', 'Known only for visits through Cloudflare', stats.countries, opened, (code) => flag(code) + countryName(code)),
    all && usage && [usageCard(usage), sharesCard(usage)],
    all && stats.load.length > 0 && loadCard(opened),
    !all && usage && siteUsageCard(usage),
    el('div', { class: 'stack' }, muted('Counted on the phone, while the server runs. No addresses of visitors are stored.'),
      el('div', { class: 'row' }, button('Start from zero', null, clearStats, { kind: 'danger', focus: 'stats-clear' }))),
  ]);
  refocus(focused);
}

function clearStats() {
  const { site } = view;
  ask('Delete these numbers?', site ? 'Those of this website, for the whole time.' : 'Those of all websites and of LazyDroidHost, for the whole time.', 'Delete',
    () => send('DELETE', site ? `sites/${site}/stats` : 'stats', undefined, 'Deleted.'), 'danger');
}

// Cards

function trafficCard(opened) {
  const { total, range } = stats;
  const [text, format] = METRICS[metric];
  return card('Traffic', 'statistics',
    // Each number is also the button that shows it in the chart.
    el('div', { class: 'metrics', role: 'group', 'aria-label': 'Shown in the chart' }, Object.entries(METRICS).map(([name, [title, write, icon]]) =>
      el('button', { type: 'button', 'aria-pressed': String(name === metric), 'data-focus': 'metric-' + name, onclick: () => { metric = name; drawStats(true); } },
        symbol(icon), el('span', {}, el('strong', { class: 'big' }, write(total[name])), el('small', {}, title))))),
    chart(text, stats.series.map((point) => ({ time: point.time, value: point[metric] })), range, format, { whole: true, opened }),
    total.bots > 0 && muted(`${many(total.bots, 'request')} came from bots. Visitors and page views are without them.`));
}

const swatch = (color) => el('span', { class: 'swatch', style: { background: color } });

function sitesCard(opened) {
  const views = stats.sites.reduce((sum, site) => sum + site.total.views, 0);
  const open = (site) => `#websites/${site.id}/statistics/${stats.range}`;
  return card('By website', 'website',
    el('div', { class: 'by-site' }, donut(stats.sites.map((site) => [siteColor(site.id), site.total.views]), count(views), 'page views'),
      el('ul', {}, stats.sites.map((site) => el('li', {}, el('a', { href: open(site), 'data-focus': 'by-' + site.id },
        swatch(siteColor(site.id)), el('span', { class: 'grow' }, site.name), el('span', { class: 'number' }, count(site.total.views))))))),
    el('details', { 'data-name': 'sites', open: opened.has('sites') }, el('summary', {}, 'All numbers'),
      table(['Website', 'Visitors', 'Views', 'Requests', 'Sent', 'Errors'], stats.sites.map(({ name, total }) =>
        [name, count(total.visitors), count(total.views), count(total.requests), size(total.bytes), count(total.errors)]))));
}

function answersCard() {
  const { total, statuses } = stats;
  const missing = Math.min(total.errors, statuses.filter((one) => one.name === '404' || one.name === '410').reduce((sum, one) => sum + one.count, 0));
  const kinds = [
    ['Worked', 'good', 'good', Math.max(0, total.requests - total.errors)],
    ['Page not found', 'warning', 'warn', missing],
    ['Failed', 'failed', 'bad', total.errors - missing],
  ];
  const codes = statuses.filter((one) => one.name >= '400').map((one) => `${one.name}: ${count(one.count)}`).join(', ');
  const speed = (time, detail) => el('div', {}, symbol('speed'), el('span', {}, el('strong', { class: 'big' }, millis(time)), el('span', { class: 'small muted' }, detail)));
  return el('section', { class: 'card' }, title('Answers', 'requests', { end: many(total.requests, 'request') }),
    bar(kinds.map(([, , tint, number]) => [`var(--${tint})`, number])),
    el('ul', { class: 'numbers' }, kinds.map(([name, icon, tint, number]) => el('li', {}, el('div', { class: 'pair' }, symbol(icon, tint), el('span', { class: 'grow' }, name), el('span', { class: 'number' }, count(number)))))),
    codes && muted(`By code: ${codes}`),
    el('hr'),
    el('div', { class: 'speeds' }, speed(total.medianMs, 'typical answer'), speed(total.slowMs, 'only 1 in 20 took longer')));
}

/** The most frequent ones, longest first. */
function rankCard(text, icon, detail, entries, opened, name = (one) => one) {
  if (!entries.length) return null;
  const most = Math.max(1, ...entries.map((entry) => entry.count));
  const row = (entry) => el('li', {}, pair(name(entry.name), count(entry.count)), el('div', { class: 'rank', style: { width: `${entry.count / most * 100}%` } }));
  return card(text, icon, muted(detail), el('ul', { class: 'numbers' }, entries.slice(0, 5).map(row)),
    entries.length > 5 && el('details', { 'data-name': text, open: opened.has(text) }, el('summary', {}, `${entries.length - 5} more`), el('ul', { class: 'numbers' }, entries.slice(5).map(row))));
}

function pair(name, number, detail, color) {
  return el('div', { class: 'pair' }, color && swatch(color), el('span', { class: 'grow' }, name, detail && muted(detail)), el('span', { class: 'number' }, number));
}

function table(head, rows) {
  return el('div', { class: 'wide' }, el('table', { class: head.length > 2 ? 'many' : null },
    head.some(Boolean) && el('thead', {}, el('tr', {}, head.map((name) => el('th', { scope: 'col' }, name)))),
    el('tbody', {}, rows.map((row) => el('tr', {}, row.map((cell) => el('td', {}, cell)))))));
}

/** What LazyDroidHost needs, next to all the rest of the phone. */
function usageCard(usage) {
  const need = (icon, name, app, phone, free) => el('div', { class: 'stack' },
    el('div', { class: 'title' }, symbol(icon, 'quiet'), el('span', { class: 'grow' }, name), el('span', { class: 'small muted' }, `${size(app)} of ${size(phone)}`)),
    bar([['var(--s0)', app], ['var(--rest)', Math.max(0, phone - free - app)]], phone));
  return card('Right now', 'phone',
    pair('Processor', percent(usage.cpuPercent), `Of all ${usage.cores} cores of the phone`),
    usage.phoneMemoryBytes > 0 && need('memory', 'Memory', usage.memoryBytes, usage.phoneMemoryBytes, usage.phoneFreeMemoryBytes),
    usage.phoneDiskBytes > 0 && need('storage', 'Storage', usage.diskBytes, usage.phoneDiskBytes, usage.phoneFreeDiskBytes),
    el('div', { class: 'legend' }, [['var(--s0)', 'LazyDroidHost'], ['var(--rest)', 'Other apps'], ['var(--track)', 'Free']].map(([color, name]) => el('span', {}, swatch(color), name))));
}

/** Which website needs how much of the storage, and what else is known about each. */
function sharesCard(usage) {
  const names = { domain: 'Tunnel of your own domain', admin: 'Admin page' };
  const color = (part) => (part.kind === 'site' ? siteColor(part.site) : 'var(--rest)');
  return el('section', { class: 'card' }, title('Who needs it', 'storage', { end: 'Storage' }),
    bar(usage.parts.map((part) => [color(part), part.diskBytes || 0])),
    el('ul', { class: 'numbers' }, usage.parts.map((part) => el('li', {}, pair(
      part.kind === 'site' ? siteOf(part.site)?.name || 'Website' : names[part.kind] || 'Shared by all', part.diskBytes == null ? '\u2013' : size(part.diskBytes),
      [part.cpuPercent != null && `${percent(part.cpuPercent)} processor`, part.memoryBytes != null && `${size(part.memoryBytes)} memory`].filter(Boolean).join(', '), color(part))))),
    muted('One program serves all websites. Its memory, and the work that can\'t be told apart, is under "Shared by all". A website only has memory of its own for its temporary address, or if it has a program.'));
}

function siteUsageCard(usage) {
  const part = usage.parts.find((one) => one.kind === 'site' && one.site === stats.site);
  if (!part) return null;
  return card('What it needs', 'processor', el('ul', { class: 'numbers' }, [
    ['Processor', percent(part.cpuPercent || 0), `Right now. In the time above: ${millis(stats.total.cpuMs)} in total`],
    part.memoryBytes != null && ['Memory', size(part.memoryBytes), 'For its temporary address and program'],
    ['Storage', size(part.diskBytes || 0), 'All versions on the phone'],
  ].filter(Boolean).map((row) => el('li', {}, pair(...row)))));
}

function loadCard(opened) {
  const memory = load === 'memoryBytes';
  return card('LazyDroidHost over time', 'time',
    choices('segments', 'Shown in the chart', { cpuPercent: 'Processor', memoryBytes: 'Memory' }, load, (name) => { load = name; drawStats(true); }),
    chart(memory ? 'Memory' : 'Processor', stats.load.map((point) => ({ time: point.time, value: point[load] })), stats.range, memory ? size : percent, { line: true, opened }));
}

// Pictures of numbers. They only repeat what is also there as text, so for a screen reader they are silent or one sentence.

/** How much of something is in use, as a ring around its symbol. [full] is from 0 to 1. */
function gauge(icon, full, number, detail, grey) {
  const circle = (attributes) => svg('circle', { cx: 36, cy: 36, r: 32, 'stroke-width': 8, pathLength: 100, ...attributes });
  const part = Math.min(1, Math.max(0, full)) * 100;
  return el('div', { class: `gauge${grey ? ' asleep' : ''}` },
    el('div', { class: 'ring' }, svg('svg', { class: 'arc', viewBox: '0 0 72 72', 'aria-hidden': 'true' }, circle({}), ...(part > 0 ? [circle({ class: 'full', 'stroke-dasharray': `${part} 200` })] : [])), symbol(icon, 'quiet')),
    el('strong', {}, number), detail);
}

/** How a whole splits up, with the whole in the middle. [parts] are colors and numbers. */
function donut(parts, number, unit) {
  const whole = parts.reduce((sum, [, value]) => sum + value, 0);
  const some = parts.filter(([, value]) => value > 0);
  const gap = some.length < 2 ? 0 : 0.6;
  let from = 0;
  const circle = (attributes) => svg('circle', { cx: 58, cy: 58, r: 51, 'stroke-width': 14, pathLength: 100, ...attributes });
  return el('div', { class: 'ring donut' },
    svg('svg', { class: 'arc', viewBox: '0 0 116 116', 'aria-hidden': 'true' }, ...(whole > 0 ? some.map(([color, value]) => {
      const part = value / whole * 100;
      const arc = circle({ style: { stroke: color }, 'stroke-dasharray': `${Math.max(0.4, part - gap)} 200`, 'stroke-dashoffset': -(from + gap / 2) });
      from += part;
      return arc;
    }) : [circle({})])),
    el('div', {}, el('strong', {}, number), unit));
}

/** How a whole splits up, as one bar. What is missing until [whole] stays empty. */
function bar(parts, whole = parts.reduce((sum, [, value]) => sum + value, 0)) {
  return el('div', { class: 'bar', 'aria-hidden': 'true' }, parts.filter(([, value]) => value > 0 && whole > 0).map(([color, value]) =>
    el('span', { style: { background: color, width: `${value / whole * 100}%` } })));
}

/** The way something went, small and without numbers. */
function spark(values, color) {
  if (values.length < 2) return el('div', { class: 'spark' });
  const most = Math.max(1, ...values);
  const at = values.map((value, i) => [i / (values.length - 1) * 100, 32 - value / most * 26]);
  const way = 'M' + at.map(([x, y]) => `${x.toFixed(1)} ${y.toFixed(1)}`).join('L');
  return el('div', { class: 'spark', style: { color, paddingRight: '8px' }, 'aria-hidden': 'true' },
    svg('svg', { viewBox: '0 0 100 38', preserveAspectRatio: 'none' }, svg('path', { class: 'under', d: `${way}V37H0Z` }), svg('path', { class: 'way', d: way })),
    el('i', { style: { top: `${at.at(-1)[1]}px` } }));
}

function axisEnd(largest, whole) {
  if (largest <= 0) return whole ? 2 : 1;
  const unit = 10 ** Math.floor(Math.log10(largest));
  const end = [1, 2, 5, 10].find((step) => step * unit >= largest * 0.999999) * unit;
  return whole ? Math.max(2, Math.ceil(end / 2) * 2) : end;
}

/**
 * Something over time, as columns or as a [line]. The words above it are for the newest moment, or for the one somebody points
 * at or goes to with the arrow keys. The same numbers are there as a table.
 */
function chart(text, points, range, format, { whole = false, line: asLine = false, opened }) {
  const [width, height, bottom, top] = [cardWidth(), 190, 166, 8];
  const largest = Math.max(0, ...points.map((point) => point.value || 0));
  const end = axisEnd(largest, whole);
  const labels = [end, end / 2, 0].map(format);
  const left = Math.max(...labels.map((label) => label.length)) * 7 + 14;
  const slot = (width - left) / (points.length || 1);
  const wide = Math.min(24, Math.max(1, slot - 2));
  const every = Math.max(1, Math.ceil(50 / slot));
  const middle = (i) => left + slot * (i + 0.5);
  const y = (value) => bottom - (bottom - top) * value / end;
  const newest = points.length - 1;
  let at = newest;

  const name = el('span', { class: 'muted' });
  const number = el('strong', {});
  const dot = svg('circle', { class: 'dot', r: 5 });
  const columns = [];
  const read = (i) => {
    at = i;
    const point = points[i];
    if (!point) { name.textContent = 'Nothing yet'; return; }
    name.textContent = sliceName(range, point.time, true);
    number.textContent = point.value == null ? 'not measured' : format(point.value);
    columns.forEach((column, one) => column?.classList.toggle('on', one === i));
    dot.style.display = asLine && point.value != null ? '' : 'none';
    if (point.value != null) { dot.setAttribute('cx', middle(i)); dot.setAttribute('cy', y(point.value)); }
  };
  const point = (event) => {
    const box = picture.getBoundingClientRect();
    read(Math.min(newest, Math.max(0, Math.floor(((event.clientX - box.left) / box.width * width - left) / slot))));
  };
  const keys = (event) => {
    const step = { ArrowLeft: -1, ArrowRight: 1 }[event.key];
    if (!step) return;
    event.preventDefault();
    read(Math.min(Math.max(0, at + step), newest));
  };
  const most = points.reduce((best, one) => (one.value > (best?.value || 0) ? one : best), null);
  const picture = svg('svg', {
    class: 'chart', viewBox: `0 0 ${width} ${height}`, role: 'img', tabindex: 0, 'data-focus': 'chart-' + (asLine ? 'line' : 'columns'), onkeydown: keys,
    onpointermove: point, onpointerdown: point, onpointerleave: () => read(newest), onblur: () => read(newest),
    'aria-label': `${text}, ${RANGES[range]}. ${most ? `Most: ${format(most.value)}, ${sliceName(range, most.time, true)}.` : 'Nothing yet.'}`,
  });
  labels.forEach((label, i) => {
    const at = top + (bottom - top) * i / 2;
    picture.append(svg('line', { class: 'grid', x1: left, x2: width, y1: at, y2: at }), svg('text', { x: left - 8, y: at + 4, 'text-anchor': 'end' }, label));
  });
  if (asLine) {
    // It has a hole where nothing was measured.
    const runs = [[]];
    points.forEach((one, i) => { if (one.value == null) runs.push([]); else runs.at(-1).push([middle(i), y(one.value)]); });
    for (const run of runs.filter((one) => one.length)) {
      const way = 'M' + run.map(([x, at]) => `${x.toFixed(1)} ${at.toFixed(1)}`).join('L');
      if (run.length > 1) picture.append(svg('path', { class: 'under', d: `${way}V${bottom}H${run[0][0].toFixed(1)}Z` }));
      // A line without a length still shows as a point.
      picture.append(svg('path', { class: 'way', d: run.length > 1 ? way : `${way}h0.01` }));
    }
    picture.append(dot);
  } else {
    points.forEach(({ value }, i) => {
      if (!(value > 0)) return columns.push(null);
      const tall = Math.max(2, bottom - y(value));
      const round = Math.min(4, wide / 2, tall);
      const column = svg('path', { class: 'column', d: `M${middle(i) - wide / 2},${bottom} v${round - tall} q0,${-round} ${round},${-round} h${wide - 2 * round} q${round},0 ${round},${round} v${tall - round} z` });
      columns.push(column);
      picture.append(column);
    });
  }
  points.forEach((one, i) => {
    if ((newest - i) % every || middle(i) < left + 14) return;
    // The newest may stand further left, to stay inside. Then, the one before it may have no room.
    const last = i === newest && middle(i) > width - 22;
    if (i < newest && middle(i) > width - 74) return;
    picture.append(svg('text', { x: last ? width : middle(i), y: height - 6, 'text-anchor': last ? 'end' : 'middle' }, sliceName(range, one.time, false)));
  });
  read(newest);
  return el('div', {}, el('div', { class: 'reading' }, name, number), picture,
    el('details', { 'data-name': text, open: opened.has(text) }, el('summary', {}, 'Show numbers'),
      table(['Time', text], [...points].reverse().map((one) => [sliceName(range, one.time, true), one.value == null ? '\u2013' : format(one.value)]))));
}

let resized = 0;
window.addEventListener('resize', () => {
  clearTimeout(resized);
  resized = setTimeout(() => {
    if (!key || !status) return;
    look.bar();
    if (view && stats) drawStats(true);
    else arrange();
  }, 150);
});
