'use strict';
// Works with the API in docs/API.md. Text from outside only ever becomes text: el() sets no HTML.

const $ = (id) => document.getElementById(id);
const STORE = 'ldh-key';
let key = null;
let status = null;
let shown = '';
let timer = 0;
/** After a tap on "Check now" for the app: when, and what the last check was before it. */
let asked = null;

/** el('button', {class: 'primary', onclick: f}, 'Text', otherElement) */
function el(tag, attributes = {}, ...children) {
  const element = document.createElement(tag);
  for (const [name, value] of Object.entries(attributes)) {
    if (name.startsWith('on')) element.addEventListener(name.slice(2), value);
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
  if ($('dialog').open) $('dialog').close();
  $('main').hidden = true;
  $('login').hidden = false;
  $('login-error').textContent = message;
  $('login-plain').hidden = location.protocol === 'https:' || ['localhost', '127.0.0.1'].includes(location.hostname);
  $('key').focus();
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

$('sign-out').addEventListener('click', () => { stored.clear(); showLogin(); });

// Keeping up to date

function showMain() {
  $('login').hidden = true;
  $('main').hidden = false;
  route();
  render();
  plan();
}

/** The part of the address behind the "#": the page, and for statistics and logs also of what. */
function route() {
  const [page, ...rest] = location.hash.slice(1).split('/').map(decodeURIComponent);
  const pages = ['websites', 'statistics', 'logs', 'settings'];
  const view = pages.includes(page) ? page : 'websites';
  for (const name of pages) $('view-' + name).hidden = name !== view;
  for (const tab of document.querySelectorAll('.tabs a')) {
    if (tab.getAttribute('href') === '#' + view) tab.setAttribute('aria-current', 'page');
    else tab.removeAttribute('aria-current');
  }
  showStats(view === 'statistics' ? rest : null);
  showLog(view === 'logs' ? rest : null);
}

window.addEventListener('hashchange', () => {
  if (!key || !status) return;
  route();
  window.scrollTo(0, 0);
});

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
    $('offline').hidden = true;
    render();
    refreshStats();
    refreshLog();
  } catch (error) {
    if (key !== used) return;
    if (error.code === 401) { stored.clear(); return showLogin('The key was changed on the phone.'); }
    $('offline').hidden = false;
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

/** Sends a change, and shows what comes of it. True if it worked. */
async function send(method, path, body, done) {
  try {
    await api(method, path, body);
    if (done) toast(done);
    await refresh();
    return true;
  } catch (error) {
    if (error.code === 401) showLogin('The key was changed on the phone.');
    else toast(error.message);
    return false;
  }
}

// What's on the page

function ago(time) {
  const minutes = Math.floor((status.time - time) / 60000);
  if (minutes < 1) return 'just now';
  const [count, unit] = minutes < 60 ? [minutes, 'minute'] : minutes < 2880 ? [Math.floor(minutes / 60), 'hour'] : [Math.floor(minutes / 1440), 'day'];
  return `${count} ${unit}${count === 1 ? '' : 's'} ago`;
}

function link(url) {
  return el('a', { href: url, target: '_blank', rel: 'noopener noreferrer' }, url);
}

function working(text, percent) {
  return el('div', {}, el('p', { class: 'muted' }, text), el('progress', percent == null ? {} : { max: 100, value: percent }));
}

function render() {
  // Nothing new: leave the page alone, also what is selected or focused in it.
  const minute = Math.floor(status.time / 60000);
  // The use of the phone always changes a little. It has a line of its own, which is kept up to date below.
  const now = JSON.stringify({ ...status, time: minute, usage: null, phone: { ...status.phone, freeBytes: Math.floor(status.phone.freeBytes / 1e8) } });
  if ($('usage-cpu')) for (const [id, text] of Object.entries(usageTexts())) $(id).textContent = text;
  if (now === shown) return;
  shown = now;
  const focused = document.activeElement?.dataset?.focus;

  $('phone-name').textContent = status.phone.model;
  $('notices').replaceChildren(...notices());
  $('phone').replaceChildren(...tiles());
  $('sites').replaceChildren(...(status.sites.length ? status.sites.map(siteCard) : [el('p', { class: 'muted' }, 'No websites yet.')]));
  $('sleep').hidden = !status.awake;
  $('order').hidden = status.sites.length < 2;
  $('settings').replaceChildren(domainCard(), appCard(), logCard(), backupCard());
  $('problems-section').hidden = !status.problems.length;
  $('problems').replaceChildren(...status.problems.map(problem));
  if (asked && status.app.update.activity === 'idle' && status.app.update.checkedAt !== asked.before) {
    // The new version shows up at the top, which may be out of sight. Long after the tap, leave the page alone.
    if (status.app.update.available && Date.now() - asked.at < 60000) {
      asked = null;
      const calm = matchMedia('(prefers-reduced-motion: reduce)').matches;
      window.scrollTo({ top: 0, behavior: calm ? 'auto' : 'smooth' });
      document.querySelector('[data-focus="app-install"]')?.focus({ preventScroll: true });
      return;
    }
    asked = null;
  }
  if (focused) document.querySelector(`[data-focus="${CSS.escape(focused)}"]`)?.focus();
}

function notices() {
  const update = status.app.update;
  const list = [];
  if (!status.awake) {
    list.push(el('p', { class: 'notice' }, 'The websites are asleep. Nobody can open them. ',
      el('button', { 'data-focus': 'start', class: 'primary', onclick: () => send('POST', 'start', undefined, 'The websites are awake.') }, 'Start')));
  }
  if (status.connection.cloudflare && !status.connection.access) {
    list.push(el('p', { class: 'notice' },
      'Anyone on the internet can open this login page. Put Cloudflare Access in front, which first checks who somebody is.',
      el('a', { href: 'https://github.com/LazyDroidHost/lazy-droid-hosting/blob/main/docs/ADMIN.md#protect-it-with-cloudflare-access', target: '_blank', rel: 'noopener noreferrer' }, 'Show me how')));
  }
  if (update.available && update.activity === 'idle') {
    list.push(el('p', { class: 'notice' }, `${update.available} of the app is ready to install. `,
      update.alone
        ? el('button', { 'data-focus': 'app-install', onclick: installApp }, 'Update')
        : 'Somebody has to tap Update on the phone.'));
  } else if (update.activity === 'downloading' || update.activity === 'installing') {
    list.push(working(`Updating the app: ${update.activity}. The phone is away for a few seconds.`, update.percent));
  }
  return list;
}

$('sleep').addEventListener('click', () => ask('Put all websites to sleep?',
  'Nobody can open them until somebody taps Start, here or on the phone. This page stays open. Temporary addresses change.', 'Stop',
  () => send('POST', 'stop', undefined, 'The websites are asleep.')));

function installApp() {
  ask('Update the app?', 'The websites and this page are offline for a few seconds, and temporary addresses change.', 'Update',
    () => send('POST', 'app/install'));
}

function tiles() {
  const { phone, domain, app } = status;
  const tile = (name, value, bad) => el('div', {}, el('dt', {}, name), el('dd', { class: bad ? 'bad' : null }, value));
  const list = [];
  if (phone.batteryPercent != null) {
    list.push(tile('Battery', `${phone.batteryPercent}%${phone.charging ? ', charging' : ''}`, phone.batteryPercent < 20 && !phone.charging));
  }
  if (phone.batteryCelsius != null) list.push(tile('Battery heat', `${Math.round(phone.batteryCelsius)} °C`, phone.batteryCelsius >= 45));
  list.push(tile('Free space', `${(phone.freeBytes / 1e9).toFixed(1)} GB`, phone.freeBytes < 1e9));
  list.push(tile('Your own domain', { off: 'Off', connecting: 'Connecting', connected: 'Connected', problem: 'Not connected' }[domain.state], domain.state === 'problem'));
  list.push(tile('App', app.version), tile('Android', phone.android));
  if (status.usage) {
    const texts = usageTexts();
    for (const [name, id] of [['Processor', 'usage-cpu'], ['Memory', 'usage-memory'], ['Storage', 'usage-disk']]) {
      list.push(el('div', {}, el('dt', {}, `${name} for the app`), el('dd', { id }, texts[id])));
    }
  }
  return list;
}

function usageTexts() {
  const { usage } = status;
  if (!usage) return {};
  return { 'usage-cpu': percent(usage.cpuPercent), 'usage-memory': size(usage.memoryBytes), 'usage-disk': size(usage.diskBytes) };
}

function siteCard(site) {
  const busyText = { checking: 'Checking for a new release', downloading: 'Downloading', unpacking: 'Unpacking' }[site.activity];
  const button = (name, action, kind) => el('button', { class: kind, 'data-focus': `${site.id}-${name}`, onclick: action }, name);
  return el('article', { class: 'card' },
    el('h3', {}, site.name),
    el('p', { class: 'muted' }, `${site.live || 'Welcome page'}, port ${site.port}`),
    site.addresses.map((address) => el('p', {}, link(address.url))),
    site.problems.map((text) => el('p', { class: 'bad' }, text)),
    programLine(site),
    status.settings.statistics && site.last24h && site.repo && el('p', { class: 'small' },
      `Last 24 hours: ${many(site.last24h.visitors, 'visitor')}, ${many(site.last24h.requests, 'request')}, ${size(site.last24h.bytes)}`),
    site.available && el('p', {}, `${site.available} is ready to install.`),
    busyText ? working(busyText, site.percent)
      : site.checkedAt && el('p', { class: 'small muted' }, `Last checked ${ago(site.checkedAt)}.`),
    el('div', { class: 'row' },
      site.available && !busyText && button('Install', () => send('POST', `sites/${site.id}/install`), 'primary'),
      site.repo && !busyText && button('Check now', () => send('POST', `sites/${site.id}/${site.updates === 'automatic' ? 'install' : 'check'}`)),
      site.appSettings && (site.appSettings.waiting || site.program?.state === 'needs-settings')
        && button('Fill in settings', () => editAppSettings(site.id), 'primary'),
      site.program?.state === 'needs-runner' && button('Choose a Runner', () => chooseRunner(site.id)),
      button('Statistics', () => { location.hash = `statistics/${site.id}/24h`; }),
      button('Log', () => { location.hash = `logs/${site.id}`; }),
      button('Settings', () => editSite(site.id))),
  );
}

/** How the program of a web app is doing. Problems are listed above it. */
function programLine(site) {
  const { program } = site;
  const texts = { starting: 'Its program is starting', running: 'Its program is running', resting: 'Its program is resting' };
  if (!program || !texts[program.state]) return null;
  return el('p', { class: 'small' }, `${texts[program.state]}, in Runner ${program.runner}.`,
    program.trial && ' This version is new. If it fails in its first minute, the one before it comes back, with its data.');
}

/** The phone always asks before it installs something, so here one can only share a Runner that is already there. */
function chooseRunner(id) {
  const site = status.sites.find((one) => one.id === id);
  if (!site?.program) return;
  const names = Object.fromEntries(status.sites.map((one) => [one.id, one.name]));
  const taken = status.runners.filter((runner) => runner.sites.length);
  const { runner } = site.program;
  const share = (number) => { close(); send('PATCH', 'sites/' + id, { runner: number }, 'Saved.'); };
  open(el('h2', {}, `A Runner for ${site.name}`),
    el('p', {}, 'A Runner is a small app on the phone that keeps web apps away from the rest of the phone, and from each other.'),
    el('p', {}, runner ? `Best is one of its own: open LazyDroidHost on the phone, then this web app, and tap Install Runner ${runner}.` : 'All of them are taken.'),
    site.program.canChooseRunner && taken.length > 0 && [
      el('h3', {}, 'Or share one'),
      el('p', { class: 'muted' }, "Web apps in the same Runner can read and change each other's data. Only do that with web apps you trust. You can't change it later."),
      el('div', { class: 'row' }, taken.map((one) => el('button', { onclick: () => share(one.number) }, `Runner ${one.number}, with ${one.sites.map((of) => names[of]).join(', ')}`))),
    ],
    el('div', { class: 'row' }, el('button', { class: 'quiet', onclick: close }, 'Close')));
}

function check(text, checked, detail, onchange) {
  return el('label', { class: 'check' }, el('input', { type: 'checkbox', checked, onchange, 'data-focus': 'check-' + text }),
    el('span', {}, text, detail && el('span', { class: 'small muted' }, detail)));
}

/** A switch that takes effect at once, and jumps back if it doesn't work. */
function setting(text, name, detail) {
  return check(text, status.settings[name], detail, async (event) => {
    if (!await send('PATCH', 'settings', { [name]: event.target.checked })) event.target.checked = !event.target.checked;
  });
}

function select(id, value, options, onchange) {
  return el('select', { id, onchange, 'data-focus': id }, Object.entries(options).map(([name, text]) => el('option', { value: name, selected: name === value }, text)));
}

const MODES = { automatic: 'Install automatically', ask: 'Ask first', off: "Don't check" };

function domainCard() {
  const { domain, settings, connection } = status;
  const names = Object.fromEntries(status.sites.map((site) => [site.id, site.name]));
  return el('div', { class: 'card' },
    el('h3', {}, 'My own domain'),
    connection.cloudflare
      ? el('p', { class: 'small muted' }, "You're connected through this tunnel. To switch it off or change its token, use the phone or its local network.")
      : [
        setting('Switched on', 'ownDomain', 'One Cloudflare Tunnel for all websites.'),
        el('p', {}, settings.hasTunnelToken ? 'Token saved. ' : 'No token yet. ',
          el('button', { 'data-focus': 'token', onclick: editToken }, settings.hasTunnelToken ? 'Change' : 'Enter')),
      ],
    domain.problem && el('p', { class: 'bad' }, domain.problem),
    domain.routes.map((route) => el('p', { class: 'small' }, link(route.address), ` → ${names[route.site] || route.service}`)));
}

function appCard() {
  const { app, settings } = status;
  return el('div', { class: 'card' },
    el('h3', {}, 'The app'),
    setting('Start with the phone', 'startWithPhone', 'After a restart, the websites come back by themselves.'),
    setting('Statistics', 'statistics', 'Counts visits and what the app needs, on the phone only and without storing who visited.'),
    el('label', { for: 'app-updates' }, 'New versions'),
    select('app-updates', settings.appUpdates, MODES, (event) => send('PATCH', 'settings', { appUpdates: event.target.value })),
    settings.appUpdates === 'automatic' && !app.update.alone && el('p', { class: 'small bad' }, "This phone can't update the app by itself, so it asks first."),
    app.update.problem && el('p', { class: 'bad' }, app.update.problem),
    app.update.activity === 'checking' ? working('Checking for a new version', null)
      : app.update.checkedAt && !app.update.available && el('p', { class: 'small muted' }, `This is the newest version. Last checked ${ago(app.update.checkedAt)}.`),
    el('div', { class: 'row' }, el('button', { 'data-focus': 'app-check', onclick: checkApp }, 'Check now')));
}

function logCard() {
  const { settings } = status;
  const days = (name, choices) => select(name, String(settings[name]),
    // It can be any number, for example from ldh.
    Object.fromEntries([...new Set([...choices, settings[name]])].sort((a, b) => a - b).map((one) => [one, one === 0 ? 'Off' : `${one} day${one === 1 ? '' : 's'}`])),
    (event) => send('PATCH', 'settings', { [name]: Number(event.target.value) }));
  return el('div', { class: 'card' },
    el('h3', {}, 'Logs'),
    el('label', { for: 'appLogDays' }, 'Keep the log of the app for'), days('appLogDays', [7, 30, 90]),
    el('label', { for: 'siteLogDays' }, 'Keep the logs of the websites for'), days('siteLogDays', [0, 1, 7, 30, 90]),
    el('p', { class: 'small muted' }, 'Each one has up to 2 MB, so that of a busy website may not go back that far.'));
}

function checkApp() {
  asked = { at: Date.now(), before: status.app.update.checkedAt };
  send('POST', 'app/check');
}

function backupCard() {
  return el('div', { class: 'card' },
    el('h3', {}, 'Backup'),
    el('p', { class: 'muted' }, "A file with your websites, their ports and all settings. The token for your own domain and the admin page aren't in it."),
    el('div', { class: 'row' },
      el('button', { 'data-focus': 'backup', onclick: saveBackup }, 'Save to a file'),
      el('button', { 'data-focus': 'restore', onclick: restoreBackup }, 'Restore')));
}

function problem(entry) {
  const site = entry.site && (status.sites.find((one) => one.id === entry.site)?.name || 'Website');
  const what = { server: 'Web server', tunnel: site ? 'Temporary address' : 'Your own domain', updates: 'New releases', program: 'Program' }[entry.source] || entry.source;
  return el('li', {}, entry.message, el('div', { class: 'small muted' },
    `${what}${site ? ` of ${site}` : ''}, ${ago(entry.since)}. `, entry.until ? 'Solved.' : 'Not solved yet.'));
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

$('add').addEventListener('click', () => {
  form('Add a website', [
    el('label', { for: 'repo' }, 'Repository'),
    el('input', { id: 'repo', placeholder: 'owner/repo', autocapitalize: 'none', autocomplete: 'off', spellcheck: 'false', required: true }),
    el('p', { class: 'small muted' }, 'A public GitHub repository whose releases have a site.zip, or for web apps with a program, an ldh-app.zip.'),
  ], 'Install', () => send('POST', 'sites', { repo: $('repo').value }));
});

/** All websites as short rows, to drag them into another order. Each change is saved at once. */
function editOrder(focused) {
  const { sites } = status;
  let saving = false;

  async function place(index, to) {
    if (saving || to === index || to < 0 || to >= sites.length) return;
    saving = true;
    await send('PATCH', 'sites/' + sites[index].id, { position: to + 1 });
    // From what the phone says now, unless somebody closed the list in the meantime.
    if (list.isConnected && $('dialog').open && status) editOrder(sites[index].id);
  }

  /** Only moves what one sees. The list itself stays until the phone has the new order. */
  function drag(index, event) {
    if (saving || event.button) return;
    const { target: handle, pointerId, clientY: start } = event;
    const rows = [...list.children];
    const height = rows[index].offsetHeight;
    const by = (now) => Math.min(Math.max(now.clientY - start, -index * height), (rows.length - 1 - index) * height);
    const target = (now) => index + Math.round(by(now) / height);
    const put = (offsets) => rows.forEach((row, at) => { row.style.transform = offsets ? `translateY(${offsets(at)}px)` : ''; });
    const move = (now) => put((at) => {
      const to = target(now);
      if (at === index) return by(now);
      return at > index && at <= to ? -height : at < index && at >= to ? height : 0;
    });
    const end = (now) => {
      handle.removeEventListener('pointermove', move);
      handle.removeEventListener('pointerup', end);
      handle.removeEventListener('pointercancel', end);
      rows[index].classList.remove('moves');
      const to = now.type === 'pointerup' ? target(now) : index;
      if (to === index) put(null);
      else place(index, to);
    };
    handle.setPointerCapture(pointerId);
    rows[index].classList.add('moves');
    handle.addEventListener('pointermove', move);
    handle.addEventListener('pointerup', end);
    handle.addEventListener('pointercancel', end);
  }

  const list = el('ul', { class: 'order' }, sites.map((site, index) => el('li', {},
    el('div', {}, site.name, el('div', { class: 'small muted' }, `Port ${site.port}`)),
    el('button', {
      class: 'quiet handle', 'data-focus': 'order-' + site.id, 'aria-label': `Move ${site.name}, now ${index + 1} of ${sites.length}. Use the up and down arrow keys.`,
      onpointerdown: (event) => drag(index, event),
      onkeydown: (event) => {
        const step = { ArrowUp: -1, ArrowDown: 1 }[event.key];
        if (!step) return;
        event.preventDefault();
        place(index, index + step);
      },
    }, '\u2261'))));
  open(el('h2', {}, 'Order of the websites'), el('p', { class: 'muted' }, 'Drag a website by its handle, or use the arrow keys.'), list,
    el('div', { class: 'row' }, el('button', { class: 'primary', onclick: close }, 'Done')));
  if (focused) list.querySelector(`[data-focus="order-${CSS.escape(focused)}"]`)?.focus();
}
$('order').addEventListener('click', () => editOrder());

function editToken() {
  form('Tunnel token', [
    el('label', { for: 'token' }, 'Token or install command from Cloudflare'),
    el('input', { id: 'token', type: 'password', autocomplete: 'off', required: true }),
    location.protocol !== 'https:' && el('p', { class: 'small muted' }, "This connection isn't encrypted. On a network you don't trust, enter it on the phone."),
  ], 'Save', () => send('PATCH', 'settings', { tunnelToken: $('token').value }, 'Saved.'));
}

/** Doesn't follow later changes on the phone: they would get in the way of typing. */
function editSite(id) {
  const site = status.sites.find((one) => one.id === id);
  if (!site) return;
  const box = (name, text, detail) => el('label', { class: 'check' }, el('input', { type: 'checkbox', id: 'site-' + name, checked: site[name] }),
    el('span', {}, text, el('span', { class: 'small muted' }, detail)));

  async function save() {
    const typed = {
      repo: $('site-repo').value.trim(), port: Number($('site-port').value), updates: $('site-updates').value,
      temporaryAddress: $('site-temporaryAddress').checked, localNetwork: $('site-localNetwork').checked,
    };
    if (!site.program) typed.singlePageApp = $('site-singlePageApp').checked;
    const changes = Object.fromEntries(Object.entries(typed).filter(([name, value]) => value !== (site[name] ?? '')));
    return !Object.keys(changes).length || send('PATCH', 'sites/' + id, changes, 'Saved.');
  }

  form(site.name, [
    el('label', { for: 'site-repo' }, 'Repository'),
    el('input', { id: 'site-repo', value: site.repo || '', placeholder: 'owner/repo', autocapitalize: 'none', autocomplete: 'off', spellcheck: 'false' }),
    el('label', { for: 'site-updates' }, 'New releases'),
    select('site-updates', site.updates, MODES),
    box('temporaryAddress', 'Temporary address', 'Anyone with the address can open the website. It changes with every start.'),
    box('localNetwork', 'Local network', 'Devices on the same network can open the website.'),
    // A program decides by itself what it answers.
    !site.program && box('singlePageApp', 'Single-page app', 'Unknown addresses show the start page.'),
    el('label', { for: 'site-port' }, 'Port'),
    el('input', { id: 'site-port', type: 'number', min: 1024, max: 65535, value: site.port, required: true }),
    el('p', { class: 'small muted' }, 'If your domain leads to this website, change the port in Cloudflare too.'),
  ], 'Save', save);

  const activate = (version) => ask(`Go live with ${version.tag}?`, 'Visitors see it at once. The next new release is installed as usual.', 'Go live',
    () => send('POST', `sites/${id}/versions/${encodeURIComponent(version.id)}/activate`, undefined, `${version.tag} is live.`));
  const remove = () => ask(`Remove ${site.name}?`, `It goes offline, and its versions are deleted from the phone${site.program ? ', with all the data it has stored' : ''}. The repository on GitHub stays as it is.`, 'Remove',
    () => send('DELETE', 'sites/' + id, undefined, 'Removed.'), 'danger');
  // The repository is only worth its space when there is more than one.
  const mixed = new Set(site.versions.map((version) => version.repo)).size > 1;
  $('dialog').firstElementChild.append(
    ...(site.appSettings ? [el('h3', {}, 'Settings of the web app'), el('div', {}, el('button', { onclick: () => editAppSettings(id) }, 'Change them'))] : []),
    ...(site.versions.length ? [el('h3', {}, 'On the phone')] : []),
    ...site.versions.map((version) => el('div', { class: 'version' },
      el('div', {}, version.tag, el('div', { class: 'small muted' }, `${mixed ? version.repo + ', ' : ''}installed ${ago(version.installedAt)}${version.bytes == null ? '' : ', ' + size(version.bytes)}`)),
      version.live ? el('span', { class: 'ok' }, 'Live') : el('button', { onclick: () => activate(version) }, 'Go live'))),
    el('hr'),
    el('div', {}, el('button', { class: 'danger', onclick: remove }, 'Remove this website')));
}

/** What a web app wants to know. The phone never sends a secret back, so it only says that there is one. */
function editAppSettings(id) {
  const asked = status.sites.find((one) => one.id === id)?.appSettings;
  if (!asked) return;
  const input = (one) => $('app-' + one.name);
  const now = (one) => one.type === 'switch' ? String(input(one).checked) : input(one).value;
  const before = (one) => one.secret ? '' : one.value ?? (one.type === 'switch' ? 'false' : '');

  function field(one) {
    const id = 'app-' + one.name;
    if (one.type === 'switch') return yesNo(id, one);
    const needed = one.required && !one.filled && one.value == null;
    const note = !one.secret || !one.filled ? '' : one.generated ? 'Saved. The phone made it up, unless somebody typed one. ' : 'Saved. ';
    return [
      el('label', { for: id }, one.label + (needed ? ' (needed)' : '')),
      one.type === 'choice' ? select(id, one.value ?? '', { ...(one.value == null && { '': 'Choose one' }), ...Object.fromEntries(one.choices.map((text) => [text, text])) })
        : el('input', {
          id, type: one.secret ? 'password' : 'text', inputmode: one.type === 'number' ? 'decimal' : null, value: one.secret ? '' : one.value ?? '',
          placeholder: one.secret && one.filled ? 'Type to replace it' : null, autocomplete: one.secret ? 'new-password' : 'off', required: needed, spellcheck: 'false',
        }),
      (note || one.help) && el('p', { class: 'small muted' }, note, one.help),
      one.secret && one.filled && !one.required && el('label', { class: 'check' }, el('input', { type: 'checkbox', id: id + '-remove' }),
        el('span', {}, one.generated ? 'Make up a new one' : 'Remove it')),
    ];
  }
  const yesNo = (id, one) => el('label', { class: 'check' }, el('input', { type: 'checkbox', id, checked: one.value === 'true' }),
    el('span', {}, one.label, one.help && el('span', { class: 'small muted' }, one.help)));

  form('Settings of the web app', [
    el('p', { class: 'muted' }, asked.waiting ? `${asked.version} needs them before it can go live. Until then, everything stays as it is.`
      : "They're encrypted on the phone. When you save, the web app starts again."),
    location.protocol !== 'https:' && asked.settings.some((one) => one.secret)
      && el('p', { class: 'small muted' }, "This connection isn't encrypted. On a network you don't trust, enter secrets on the phone."),
    asked.settings.map(field),
  ], 'Save', () => {
    const changes = {};
    for (const one of asked.settings) {
      if ($(`app-${one.name}-remove`)?.checked) changes[one.name] = null;
      else if (now(one) !== before(one)) changes[one.name] = now(one);
    }
    return !Object.keys(changes).length || send('PATCH', `sites/${id}/app-settings`, changes, 'Saved.');
  });
}

function download(text, type, name) {
  const url = URL.createObjectURL(new Blob([text], { type }));
  el('a', { href: url, download: name }).click();
  setTimeout(() => URL.revokeObjectURL(url), 10000);
}

async function saveBackup() {
  try {
    const backup = await api('GET', 'backup');
    download(JSON.stringify(backup, null, 2), 'application/json', `lazydroidhost-backup-${new Date().toISOString().slice(0, 10)}.json`);
  } catch (error) {
    toast(error.message);
  }
}

function restoreBackup() {
  const input = el('input', { type: 'file', onchange: async () => {
    const file = input.files[0];
    if (!file) return;
    if (file.size > 1024 * 1024) return toast("This isn't a backup of LazyDroidHost.");
    const text = await file.text();
    ask('Restore this backup?', `The websites on the phone are replaced by those in ${file.name}. The phone downloads their newest releases from GitHub.`, 'Restore',
      () => send('PUT', 'backup', text, 'Restored.'), 'danger');
  } });
  input.click();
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
