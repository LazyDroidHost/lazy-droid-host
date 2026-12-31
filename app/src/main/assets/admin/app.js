'use strict';
// The frame of the page: signing in, the way around, keeping up to date, and the parts that all pages are made of.
// Works with the API in docs/API.md. Text from outside only ever becomes text: el() sets no HTML.

const $ = (id) => document.getElementById(id);
const STORE = 'ldh-key';
let key = null;
let status = null;
/** The phone didn't answer the last time. What is on the page is from before that. */
let silent = false;
/** Where somebody is: the page, and for one website its ID and tab. The rest is up to the page. */
let place = { page: 'websites' };
let shown = '';
let timer = 0;
/** After a tap on "Check now" for the app: when, and what the last check was before it. */
let asked = null;

/** el('button', {class: 'primary', onclick: f}, 'Text', otherElement) */
function el(tag, attributes = {}, ...children) {
  const element = document.createElement(tag);
  for (const [name, value] of Object.entries(attributes)) {
    if (name.startsWith('on')) element.addEventListener(name.slice(2), value);
    // Set from here, because the page's rules forbid styles in the markup.
    else if (name === 'style') Object.assign(element.style, value);
    else if (value === true) element.setAttribute(name, '');
    else if (value !== false && value != null) element.setAttribute(name, value);
  }
  element.append(...children.flat(Infinity).filter((child) => child != null && child !== false));
  return element;
}

// Storage can be switched off in a browser. Then the key only lasts until the page is closed.
const stored = {
  read() { try { return localStorage.getItem(STORE) || sessionStorage.getItem(STORE); } catch { return null; } },
  write(value, stay) { try { (stay ? localStorage : sessionStorage).setItem(STORE, value); } catch { /* see above */ } },
  clear() { try { localStorage.removeItem(STORE); sessionStorage.removeItem(STORE); } catch { /* see above */ } },
};

class ApiError extends Error {
  constructor(code, message) { super(message); this.code = code; }
}

async function api(method, path, body) {
  let response;
  try {
    response = await fetch('/api/v1/' + path, {
      method,
      headers: { Authorization: 'Bearer ' + key },
      body: body === undefined ? undefined : typeof body === 'string' ? body : JSON.stringify(body),
      cache: 'no-store',
    });
  } catch {
    throw new ApiError(0, "The phone doesn't answer.");
  }
  const text = await response.text();
  let answer = null;
  // Cloudflare answers with a web page while the tunnel is down.
  try { answer = text ? JSON.parse(text) : null; } catch { throw new ApiError(0, "The phone doesn't answer."); }
  if (!response.ok) throw new ApiError(response.status, answer?.error || `The phone answered ${response.status}.`);
  return answer;
}

// Signing in

function showLogin(message = '') {
  clearTimeout(timer);
  key = status = null;
  shown = '';
  silent = false;
  if ($('dialog').open) $('dialog').close();
  $('main').hidden = true;
  $('login').hidden = false;
  $('login-droid').replaceChildren(droid('plain'));
  $('login-error').textContent = message;
  $('login-plain').hidden = location.protocol === 'https:' || ['localhost', '127.0.0.1'].includes(location.hostname);
  $('key').focus();
  look.bar();
}

$('login-form').addEventListener('submit', async (event) => {
  event.preventDefault();
  // Only what can go into a header. Everything else can't be part of a key anyway.
  key = $('key').value.replace(/[^\x21-\x7e]/g, '');
  try {
    status = await api('GET', 'status');
    stored.clear();
    stored.write(key, $('stay').checked);
    $('key').value = '';
    showMain();
  } catch (error) {
    showLogin(error.code === 401 ? 'This key is wrong.' : error.message);
  }
});

function signOut() {
  stored.clear();
  showLogin();
}

// The way around

const TABS = { overview: ['Overview', 'overview'], statistics: ['Statistics', 'statistics'], log: ['Log', 'log'], settings: ['Settings', 'settings'] };
const PAGES = ['websites', 'statistics', 'logs', 'settings'];

for (const item of $('menu').children) item.prepend(el('span', { class: 'pill' }, symbol(item.dataset.symbol)));

/** #websites, #websites/<id>/<tab>, #statistics, #logs or #settings. Statistics and logs have one part more. */
function readPlace() {
  let parts;
  try { parts = location.hash.slice(1).split('/').map(decodeURIComponent); } catch { parts = []; }
  const [page, site, tab, rest] = parts;
  if (page === 'websites' && siteOf(site)) return { page: 'website', site, tab: Object.hasOwn(TABS, tab) ? tab : 'overview', rest };
  return PAGES.includes(page) ? { page, rest: site } : { page: 'websites' };
}

const siteOf = (id) => status.sites.find((one) => one.id === id);
const goTo = (...parts) => { location.hash = parts.filter(Boolean).map(encodeURIComponent).join('/'); };

function showMain() {
  $('login').hidden = true;
  $('main').hidden = false;
  route();
  plan();
}

function route() {
  place = readPlace();
  const section = place.page === 'website' ? 'websites' : place.page;
  for (const item of $('menu').children) mark(item, item.getAttribute('href') === '#' + section);
  $('tabs').hidden = place.page !== 'website';
  if (place.page === 'website') {
    $('tabs').replaceChildren(...Object.entries(TABS).map(([name, [title, icon]]) =>
      mark(el('a', { href: `#websites/${place.site}/${name}`, 'data-focus': 'tab-' + name }, symbol(icon), title), name === place.tab)));
  }
  $('filters').replaceChildren();
  shown = '';
  showStats(place.page === 'statistics' || place.tab === 'statistics');
  showLog(place.page === 'logs' || place.tab === 'log');
  render();
}

function mark(item, current) {
  if (current) item.setAttribute('aria-current', 'page');
  else item.removeAttribute('aria-current');
  return item;
}

window.addEventListener('hashchange', () => {
  if (!key || !status) return;
  const focused = document.activeElement?.dataset?.focus;
  route();
  refocus(focused);
  window.scrollTo(0, 0);
});

// Keeping up to date

function busy() {
  return status && (status.app.update.activity !== 'idle' || status.sites.some((site) => site.activity !== 'idle'));
}

function plan() {
  clearTimeout(timer);
  if (key && !document.hidden) timer = setTimeout(refresh, busy() ? 1000 : 5000);
}

async function refresh() {
  if (!key) return;
  const used = key;
  try {
    const fresh = await api('GET', 'status');
    if (key !== used) return;
    status = fresh;
    silent = false;
    render();
    refreshStats();
    refreshLog();
  } catch (error) {
    if (key !== used) return;
    if (error.code === 401) { stored.clear(); return showLogin('The key was changed on the phone.'); }
    silent = true;
    render();
  }
  plan();
}

document.addEventListener('visibilitychange', () => { if (!document.hidden) refresh(); });

function toast(text) {
  $('toast').textContent = text;
  $('toast').hidden = false;
  clearTimeout(toast.timer);
  toast.timer = setTimeout(() => { $('toast').hidden = true; }, 6000);
}

/** Sends a change, and shows what comes of it. What the phone answered, or true, if it worked. Otherwise false. */
async function send(method, path, body, done) {
  try {
    const answer = await api(method, path, body);
    if (done) toast(done);
    await refresh();
    return answer ?? true;
  } catch (error) {
    if (error.code === 401) showLogin('The key was changed on the phone.');
    else toast(error.message);
    return false;
  }
}

// What's on the page

/** Nothing is happening there: the websites sleep, or the phone doesn't answer. Then, everything about them is grey. */
const asleep = () => silent || !status.awake;

function render() {
  drawHead();
  // Nothing new: leave the page alone, also what is selected or focused in it.
  const now = JSON.stringify({
    ...status, silent, curves: curveKey(), time: Math.floor(status.time / 60000), usage: null,
    // They always change a little. Their card is kept up to date by itself.
    phone: { ...status.phone, freeBytes: 0, batteryPercent: 0, batteryCelsius: 0 },
  });
  drawPhone();
  if (now === shown) return;
  shown = now;
  const focused = document.activeElement?.dataset?.focus;
  $('notices').replaceChildren(...notices());
  if (place.page === 'website' && !siteOf(place.site)) goTo('websites');
  else if (place.page === 'websites') show(homeCards());
  else if (place.page === 'website' && place.tab === 'overview') show(overviewCards(siteOf(place.site)));
  // Following a change here would get in the way of typing.
  else if (place.page === 'website' && place.tab === 'settings' && !isTyping()) show(siteSettingCards(siteOf(place.site)));
  else if (place.page === 'settings') show(settingCards());
  if (asked && status.app.update.activity === 'idle' && status.app.update.checkedAt !== asked.before) {
    // The new version shows up at the top, which may be out of sight. Long after the tap, leave the page alone.
    if (status.app.update.available && Date.now() - asked.at < 60000) {
      asked = null;
      window.scrollTo({ top: 0, behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth' });
      document.querySelector('[data-focus="app-install"]')?.focus({ preventScroll: true });
      return;
    }
    asked = null;
  }
  refocus(focused);
}

function refocus(name) {
  if (name && document.activeElement?.dataset?.focus !== name) document.querySelector(`[data-focus="${CSS.escape(name)}"]`)?.focus({ preventScroll: true });
}

/** The colored top: where somebody is, how things are, and the droid. */
function drawHead() {
  const site = place.page === 'website' && siteOf(place.site);
  const grey = asleep();
  const phone = status.phone.model;
  const all = many(status.sites.length, 'website');
  const away = "The phone doesn't answer. Trying again.";
  const [title, detail, pose] = {
    websites: [phone, status.awake ? `Awake. Serving ${all}.` : `Asleep. Start to serve ${all}.`, 'plain'],
    website: [site?.name || 'Website', site && [siteState(site)[0], site.live].filter(Boolean).join(', '), 'plain'],
    statistics: ['Statistics', statsHeadline(), 'statistics'],
    logs: ['Logs', 'What happened, and when', 'log'],
    settings: ['Settings', `LazyDroidHost ${status.app.version}`, 'settings'],
  }[place.page];
  const now = JSON.stringify([place.page, place.site, title, detail, grey, silent, status.awake, site && status.sites.indexOf(site)]);
  if (drawHead.shown === now && $('head').hasChildNodes()) return;
  drawHead.shown = now;
  const focused = document.activeElement?.dataset?.focus;
  $('head').className = grey ? 'asleep' : '';
  document.title = `${title} \u2013 LazyDroidHost`;
  const buttons = place.page === 'websites' && !silent && (status.awake
    ? button('Stop', 'stop', putToSleep, { focus: 'awake' })
    : button('Start', 'start', () => send('POST', 'start', undefined, 'The websites are awake.'), { kind: 'primary', focus: 'awake' }));
  $('head').replaceChildren(...[
    site && el('a', { class: 'back', href: '#websites', 'aria-label': 'Back to all websites', 'data-focus': 'back' }, symbol('back')),
    el('div', { class: 'grow' }, el('h1', {}, title), el('p', {}, silent ? away : detail), buttons && el('div', { class: 'row' }, buttons)),
    site ? letter(site, grey) : droid(pose, grey),
  ].filter(Boolean));
  refocus(focused);
  look.bar();
}

function putToSleep() {
  ask('Put all websites to sleep?', 'Nobody can open them until somebody taps Start, here or on the phone. This page stays open. Temporary addresses change.', 'Stop',
    () => send('POST', 'stop', undefined, 'The websites are asleep.'));
}

function notices() {
  const update = status.app.update;
  const notice = (icon, text, ...more) => el('div', { class: 'notice' }, symbol(icon, 'warn'), el('p', { class: 'grow' }, text), ...more);
  const list = [];
  if (silent) list.push(notice('warning', `The phone doesn't answer. What is below is from ${new Date(status.time).toLocaleTimeString('en-US', { hour: '2-digit', minute: '2-digit', hourCycle: 'h23' })}. If this stays, reload the page.`));
  if (location.protocol === 'http:' && !['localhost', '127.0.0.1', '::1', '[::1]'].includes(location.hostname)) {
    list.push(notice('warning', "This connection isn't encrypted. Your key travels in plain text on this network. Turn on HTTPS in the app under Connect.",
      el('a', { href: 'https://github.com/LazyDroidHost/lazy-droid-host/blob/main/docs/HTTPS.md', target: '_blank', rel: 'noopener noreferrer' }, 'Show me how')));
  }
  if (status.connection.readOnly) list.push(notice('key', "You signed in with the read-only key, so you can't change anything here."));
  if (status.connection.cloudflare && !status.connection.access) {
    list.push(notice('warning', 'Anyone on the internet can open this login page. Put Cloudflare Access in front, which first checks who somebody is.',
      el('a', { href: 'https://github.com/LazyDroidHost/lazy-droid-host/blob/main/docs/ADMIN.md#protect-it-with-cloudflare-access', target: '_blank', rel: 'noopener noreferrer' }, 'Show me how')));
  }
  if (update.available && update.activity === 'idle') {
    list.push(el('div', { class: 'notice' }, symbol('update'), el('p', { class: 'grow' }, `${update.available} of LazyDroidHost is ready to install.`, !update.alone && ' Somebody has to tap Update on the phone.'),
      update.alone && button('Update', null, installApp, { kind: 'primary', focus: 'app-install' })));
  } else if (update.activity === 'downloading' || update.activity === 'installing') {
    list.push(el('div', { class: 'card' }, working(`Updating LazyDroidHost: ${update.activity}. The phone is away for a few seconds.`, update.percent)));
  }
  const { runnerUpdates: runners } = status;
  if (runners.updating) list.push(el('div', { class: 'card' }, working(`Updating Runner ${runners.updating}. Its web app is offline for a few seconds.`, null)));
  else if (runners.outdated.length && update.activity === 'idle') {
    list.push(el('div', { class: 'notice' }, symbol('update'), el('p', { class: 'grow' }, `${oldRunners()}.`, !runners.alone && ' Somebody has to tap Update on the phone.'),
      runners.alone && button(runners.outdated.length > 1 ? 'Update all' : 'Update', null, updateRunners, { kind: 'primary', focus: 'runners-update' })));
  }
  return list;
}

/** Which of the small apps for web apps are older than those in the app. */
function oldRunners() {
  const { outdated } = status.runnerUpdates;
  return outdated.length === 1 ? `Runner ${outdated[0]} needs an update` : `Runners ${outdated.slice(0, -1).join(', ')} and ${outdated.at(-1)} need an update`;
}

const updateRunners = () => send('POST', 'runners/update');

function installApp() {
  ask('Update LazyDroidHost?', 'The websites and this page are offline for a few seconds, and temporary addresses change.', 'Update',
    () => send('POST', 'app/install'));
}

function ago(time) {
  const minutes = Math.floor((status.time - time) / 60000);
  if (minutes < 1) return 'just now';
  const [count, unit] = minutes < 60 ? [minutes, 'minute'] : minutes < 2880 ? [Math.floor(minutes / 60), 'hour'] : [Math.floor(minutes / 1440), 'day'];
  return `${count} ${unit}${count === 1 ? '' : 's'} ago`;
}

// Cards

const GAP = 12;
/** Which card stands on which side. As long as the cards are the same, so are the sides, or cards would jump across while one grows. */
let sides = { of: [], key: '' };
const grown = new ResizeObserver(() => requestAnimationFrame(arrange));

/** Fills the page with [cards]. Where there is room for two columns, they stand next to each other, unless it's a list to read. */
function show(cards, { list = false } = {}) {
  const view = $('view');
  view.className = list ? 'one' : '';
  view.replaceChildren(...cards.flat(Infinity).filter(Boolean));
  arrange();
  grown.disconnect();
  for (const card of view.children) grown.observe(card);
}

/**
 * Two columns. The cards of a list ("in-rows") read like text, from left to right and then down, and "whole" ones take both columns.
 * All others go to the shorter side. The order on the page stays as it is, also for a screen reader. Like Cards() in design/.
 */
function arrange() {
  const view = $('view');
  const cards = [...view.children];
  const two = !view.classList.contains('one') && cards.length > 1 && view.clientWidth >= 620;
  view.classList.toggle('two', two);
  if (!two) {
    for (const card of cards) Object.assign(card.style, { gridColumn: '', gridRow: '' });
    return;
  }
  const heights = cards.map((card) => Math.ceil(card.getBoundingClientRect().height));
  const spots = cards.map((card) => ['whole', 'in-rows'].find((spot) => card.classList.contains(spot)));
  const at = [place.page, place.site, place.tab, ...spots].join('/');
  const known = sides.key === at;
  if (!known) sides = { key: at, of: [] };
  const columns = [0, 0];
  cards.forEach((card, i) => {
    const whole = spots[i] === 'whole';
    const listed = spots[i] === 'in-rows';
    if (!known) {
      if (listed) sides.of[i] = spots[i - 1] === 'in-rows' ? 1 - sides.of[i - 1] : 0;
      else sides.of[i] = !whole && columns[1] < columns[0] ? 1 : 0;
    }
    const side = sides.of[i];
    if (whole || (listed && side === 0)) columns.fill(Math.max(...columns));
    Object.assign(card.style, { gridColumn: whole ? '1 / -1' : String(side + 1), gridRow: `${columns[side] + 1} / span ${heights[i] + GAP}` });
    columns[side] += heights[i] + GAP;
    if (whole) columns.fill(Math.max(...columns));
  });
}

/** How wide the inside of a card is, on a page with two columns if there is room. */
function cardWidth() {
  const width = $('notices').clientWidth;
  return Math.max(220, (width >= 620 ? (width - GAP) / 2 : width) - 32);
}

function title(text, icon, { end, tint } = {}) {
  return el('div', { class: 'title' }, symbol(icon, tint), el('h2', {}, text), end && el('span', { class: 'small muted' }, end));
}

function card(text, icon, ...content) {
  return el('section', { class: 'card' }, title(text, icon), ...content);
}

function button(text, icon, onclick, { kind, focus, disabled } = {}) {
  return el('button', { type: 'button', class: kind, disabled, onclick, 'data-focus': focus || text }, icon && symbol(icon), text);
}

/** A row with its symbol, what it is, and more about it. [end] is what somebody can do with it. */
function line(icon, text, detail, end, tint = '') {
  return el('div', { class: 'line' }, el('span', { class: 'tile' }, symbol(icon, tint)),
    el('div', { class: 'grow' }, text, detail && el('div', { class: 'small muted' }, detail)), end);
}

/** The whole row is one switch. It takes effect at once, and jumps back if it doesn't work. */
function toggle(icon, text, detail, checked, change) {
  const input = el('input', { type: 'checkbox', role: 'switch', checked, 'data-focus': 'switch-' + text, onchange: async () => {
    if (!await change(input.checked)) input.checked = !input.checked;
  } });
  return el('label', { class: 'line switch' }, el('span', { class: 'tile' }, symbol(icon)),
    el('span', { class: 'grow' }, text, detail && el('div', { class: 'small muted' }, detail)), input);
}

/** A few choices side by side. [choices] are names and texts. */
function choices(kind, label, options, chosen, choose) {
  return el('div', { class: kind, role: 'group', 'aria-label': label }, Object.entries(options).map(([name, text]) =>
    el('button', { type: 'button', 'aria-pressed': String(name === chosen), 'data-focus': `${label}-${name}`, onclick: () => { if (name !== chosen) choose(name); } }, text)));
}

/** One below the other, for longer texts. */
function radios(label, options, chosen, choose) {
  return el('div', { role: 'radiogroup', 'aria-label': label }, Object.entries(options).map(([name, text]) => {
    const input = el('input', { type: 'radio', name: label, checked: name === chosen, 'data-focus': `${label}-${name}`, onchange: async () => {
      if (!await choose(name)) { shown = ''; render(); }
    } });
    return el('label', { class: 'check' }, input, text);
  }));
}

/** [options] are pairs of a value and its text. Not an object: that would put an ID that is a number first. */
function select(id, value, options, onchange) {
  return el('select', { id, onchange, 'data-focus': id }, options.map(([name, text]) => el('option', { value: name, selected: name === value }, text)));
}

const wrong = (text) => el('p', { class: 'wrong' }, symbol('warning'), el('span', { class: 'grow' }, text));
const muted = (...text) => el('p', { class: 'small muted' }, ...text);

function working(text, percent) {
  return el('div', {}, muted(text), percent == null ? el('div', { class: 'running' }) : el('progress', { max: 100, value: percent, 'aria-label': text }));
}

/** A field with a button that saves it. Until then, nothing overwrites what somebody types. */
function field(id, label, value, { hint, yes = 'Save', ...attributes }, save) {
  const input = el('input', { id, value, 'data-was': value, 'data-focus': id, autocapitalize: 'none', autocomplete: 'off', spellcheck: 'false', required: true, ...attributes, oninput: () => { submit.disabled = input.value === input.dataset.was; } });
  const submit = el('button', { disabled: true, 'data-focus': id + '-save' }, yes);
  return el('form', { class: 'stack', onsubmit: async (event) => {
    event.preventDefault();
    const { was } = input.dataset;
    input.dataset.was = input.value;
    submit.disabled = true;
    if (await save(input.value)) return;
    input.dataset.was = was;
    submit.disabled = false;
  } }, el('label', { for: id }, label), el('div', { class: 'with-button' }, input, submit), hint && muted(hint));
}
const isTyping = () => [...$('view').querySelectorAll('input[data-was]')].some((input) => input.value !== input.dataset.was);

/** Browsers only have a clipboard for pages with encryption, and on the phone's network there is none. */
async function copy(text) {
  try {
    await navigator.clipboard.writeText(text);
  } catch {
    const area = el('textarea', { readonly: true, class: 'hidden-title' }, text);
    document.body.append(area);
    area.select();
    const copied = document.execCommand('copy');
    area.remove();
    if (!copied) return toast(text);
  }
  toast('Copied.');
}

// Dialogs

function open(...content) {
  const dialog = $('dialog');
  dialog.replaceChildren(el('div', { class: 'card' }, ...content));
  if (!dialog.open) dialog.showModal();
}
const close = () => $('dialog').close();
$('dialog').addEventListener('click', (event) => { if (event.target === $('dialog')) close(); });

function buttons(yes, action, kind = 'primary') {
  return el('div', { class: 'row' },
    el('button', { class: kind, type: action ? 'button' : 'submit', onclick: action }, yes),
    el('button', { class: 'quiet', type: 'button', onclick: close }, 'Cancel'));
}

function ask(title, text, yes, action, kind) {
  open(el('h2', {}, title), el('p', {}, text), buttons(yes, () => { close(); action(); }, kind));
}

function form(title, fields, yes, submit) {
  open(el('h2', {}, title), el('form', { class: 'stack', onsubmit: async (event) => { event.preventDefault(); if (await submit()) close(); } }, fields, buttons(yes)));
}

function download(text, type, name) {
  const url = URL.createObjectURL(new Blob([text], { type }));
  el('a', { href: url, download: name }).click();
  setTimeout(() => URL.revokeObjectURL(url), 10000);
}

// Start. The other scripts have to be there first.

async function start() {
  key = stored.read();
  if (!key) return showLogin();
  try {
    status = await api('GET', 'status');
    showMain();
  } catch (error) {
    if (error.code === 401) { stored.clear(); return showLogin('The key was changed on the phone.'); }
    showLogin(error.message);
    // For example while the app updates itself. The key is still stored, unless somebody typed a new one.
    if (error.code === 0) setTimeout(() => { if (!key && !$('key').value) start(); }, 5000);
  }
}
document.addEventListener('DOMContentLoaded', start);
