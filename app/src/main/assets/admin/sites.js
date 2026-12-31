'use strict';
// The websites: all of them, and each one with its overview and settings. Uses the parts from app.js, and the charts from stats.js.

/** The last 24 hours of each website, hour by hour. */
let curves = {};
let curvesAt = 0;

function curveKey() {
  if (place.page === 'websites' || place.tab === 'overview') readCurves();
  return Object.values(curves);
}

/** Now and then, and one after the other: the phone has other things to do. */
async function readCurves() {
  if (!status.settings.statistics || silent || Date.now() - curvesAt < 60000) return;
  curvesAt = Date.now();
  const fresh = {};
  try {
    for (const site of status.sites) if (site.repo) fresh[site.id] = (await api('GET', `sites/${site.id}/stats?range=24h`)).series.map((point) => point.visitors);
  } catch { return; /* The page's own refresh takes care of a phone that doesn't answer. */ }
  curves = fresh;
  if (key && status) render();
}

// All websites

function homeCards() {
  return [
    el('section', { class: 'card whole', id: 'phone' }, phoneContent()),
    status.sites.map(siteCard),
    el('div', { class: 'row whole' }, button('Add a website', 'add', addSite, { focus: 'add' }),
      status.sites.length > 1 && button('Change order', 'order', () => editOrder(), { focus: 'order' })),
    status.problems.length > 0 && el('section', { class: 'card whole' }, title(status.problems.length > 1 ? 'Last problems' : 'Last problem', 'warning', { tint: 'warn' }),
      el('ul', { class: 'stack' }, status.problems.map(problem))),
  ];
}

function phoneContent() {
  const { phone, usage, domain } = status;
  const heat = phone.batteryCelsius != null && `${Math.round(phone.batteryCelsius)} \u00b0C`;
  const used = (all, free) => [(all - free) / all, size(all - free), `of ${size(all)}`];
  const grey = asleep();
  return [
    title('This phone', 'phone', { end: `Android ${phone.android}` }),
    el('div', { class: 'gauges' },
      phone.batteryPercent != null && gauge('battery', phone.batteryPercent / 100, `${phone.batteryPercent}%`, [heat || 'Battery', phone.charging && 'charging'].filter(Boolean).join(', '), grey),
      usage && [
        gauge('processor', usage.cpuPercent / 100, percent(usage.cpuPercent), 'Processor', grey),
        usage.phoneMemoryBytes > 0 && gauge('memory', ...used(usage.phoneMemoryBytes, usage.phoneFreeMemoryBytes), grey),
        usage.phoneDiskBytes > 0 && gauge('storage', ...used(usage.phoneDiskBytes, usage.phoneFreeDiskBytes), grey),
      ]),
    phone.batteryPercent < 20 && phone.batteryPercent != null && !phone.charging && wrong('The battery is almost empty.'),
    phone.batteryCelsius >= 45 && wrong('The battery is too hot. Put the phone somewhere cooler.'),
    phone.freeBytes < 1e9 && wrong(`Only ${size(phone.freeBytes)} of storage are left.`),
    domain.problem && wrong(`Your own domain: ${domain.problem}`),
  ].filter(Boolean);
}

/** The phone's numbers always change a little, so its card is apart from the rest of the page. */
function drawPhone() {
  const { phone, usage } = status;
  const now = JSON.stringify([phone, asleep(), usage && [percent(usage.cpuPercent), size(usage.phoneFreeMemoryBytes), size(usage.phoneFreeDiskBytes)]]);
  if (!$('phone') || drawPhone.shown === now) return;
  drawPhone.shown = now;
  $('phone').replaceChildren(...phoneContent());
}

/** The first letter of a website on its color. The name is always next to it. */
function letter(site, grey) {
  const initial = [...site.name].find((one) => /[\p{L}\p{N}]/u.test(one)) || '?';
  return el('span', { class: `letter p${status.sites.indexOf(site)}${grey ? ' asleep' : ''}`, 'aria-hidden': 'true' }, initial.toUpperCase());
}

/** The color of a website, by its place in the list. All after the last color share one. */
function siteColor(id) {
  const at = status.sites.findIndex((one) => one.id === id);
  return at >= 0 && at < 4 ? `var(--s${at})` : 'var(--rest)';
}

const STUCK = ['needs-runner', 'needs-settings', 'resting'];

/** In a word: how it is, with a symbol if it runs or can't. */
function siteState(site) {
  if (silent) return ['Unknown'];
  if (!status.awake) return ['Offline'];
  if (!site.live) return ['Empty'];
  if (STUCK.includes(site.program?.state)) return ['Not running', 'warning', 'warn'];
  return [site.addresses.some((address) => address.kind !== 'local') ? 'Online' : 'Running', 'good', 'good'];
}

function siteCard(site) {
  const [state, icon, tint] = siteState(site);
  const where = site.addresses[0]?.url.replace(/^https?:\/\//, '').replace(/\/$/, '') || `Port ${site.port}`;
  return el('article', { class: 'card site in-rows' },
    el('div', { class: 'line' }, letter(site, asleep()),
      el('div', { class: 'names' }, el('h3', {}, el('a', { href: `#websites/${site.id}`, 'data-focus': 'site-' + site.id }, site.name)), el('div', { class: 'small muted' }, where)),
      el('span', { class: 'state' }, icon && symbol(icon, tint), el('span', { class: icon ? null : 'muted' }, state))),
    visitors(site),
    activity(site));
}

function visitors(site) {
  if (!status.settings.statistics || !site.repo || !site.last24h) return null;
  const { visitors: number } = site.last24h;
  return el('div', { class: 'visitors' },
    el('div', {}, el('strong', { class: 'big' }, count(number)), el('span', { class: 'small muted' }, number === 1 ? 'visitor in 24 hours' : 'visitors in 24 hours')),
    spark(curves[site.id] || [], asleep() ? 'var(--asleep)' : siteColor(site.id)));
}

/** What the phone is doing with it right now, what needs a look, and the buttons for that. */
function activity(site) {
  const busyText = { checking: 'Checking for a new release', downloading: 'Downloading', unpacking: 'Unpacking' }[site.activity];
  const { program } = site;
  const asks = site.appSettings && (site.appSettings.waiting || program?.state === 'needs-settings');
  const buttons = [
    site.available && !busyText && button('Install', null, () => send('POST', `sites/${site.id}/install`), { kind: 'primary', focus: site.id + '-install' }),
    asks && button('Fill in settings', null, () => editAppSettings(site.id), { kind: 'primary', focus: site.id + '-asks' }),
    program?.state === 'needs-runner' && button('Choose a Runner', null, () => chooseRunner(site.id), { focus: site.id + '-runner' }),
  ].filter(Boolean);
  return [
    busyText && working(busyText, site.percent),
    site.problems.map(wrong),
    site.movedTo && renamed(site),
    site.available && el('p', {}, `${site.available} is ready to install.`),
    program?.state === 'starting' && muted('Its program is starting.'),
    buttons.length > 0 && el('div', { class: 'row' }, buttons),
  ];
}

/** GitHub leads from the old name to the new one, but the signature of a web app is only good for one of them. */
function renamed(site) {
  return line('website', `This repository is now called ${site.movedTo}`, site.program ? 'With the new name, the web app keeps its data and settings.' : 'With the new name, everything else stays as it is.',
    button('Use the new name', null, () => send('PATCH', `sites/${site.id}`, { repo: site.movedTo, keepData: true }), { focus: site.id + '-renamed', disabled: site.activity !== 'idle' }));
}

/** Changes where a website comes from. Only the user knows if it's still the same web app, and that decides who gets to see its data. */
async function changeSource(site, source) {
  const save = (more) => send('PATCH', `sites/${site.id}`, { ...source, ...more });
  // With its server, as the phone writes it.
  const full = [status.gitServers.find((one) => one.id === source.gitServer)?.host, source.repo].filter(Boolean).join('/').toLowerCase();
  const same = (one) => one && source.repo.toLowerCase() === one.toLowerCase();
  if (same(site.movedTo) && !source.gitServer) return save({ keepData: true });
  const now = site.gitServer ? site.repo.slice(site.repo.indexOf('/') + 1) : site.repo;
  if (!site.program || (same(now) && (source.gitServer || null) === site.gitServer)) return save();
  const answer = (keepData) => async () => {
    close();
    const input = $('site-repo');
    if (!await save({ keepData }) || !input) return;
    // Otherwise the page would take it for something that still has to be saved, and never show anything new.
    input.dataset.was = input.value;
    shown = '';
    render();
  };
  const before = site.earlierRepos.includes(full);
  open(el('h2', {}, 'Still the same web app?'),
    before && el('p', {}, `${source.repo} was here before, and still has its own data from then.`),
    el('p', {}, `If ${site.name} only has a new name or a new place, keep its data. ${source.repo} then goes on with all that it has stored and with its settings, also the secret ones. It has to be signed with the same key.`),
    el('p', {}, 'Another web app has to start empty. The data from before then stays on the phone, out of its reach, until you remove this website.'),
    el('div', { class: 'row' }, before && el('button', { class: 'primary', onclick: answer() }, 'Go on with its own data from before'),
      el('button', { class: before ? null : 'primary', onclick: answer(true) }, before ? 'Same web app as now, keep the data of now' : 'Same web app, keep its data'), el('button', { onclick: answer(false) }, 'Another one, start empty'),
      el('button', { class: 'quiet', onclick: close }, 'Cancel')));
  // What was typed stays there, and the form stays open behind the question.
  return false;
}

function problem(entry) {
  const site = entry.site && (siteOf(entry.site)?.name || 'Website');
  const what = { server: 'Web server', tunnel: site ? 'Temporary address' : 'Your own domain', updates: 'New releases', program: 'Program' }[entry.source] || entry.source;
  return el('li', {}, entry.message, muted(`${what}${site ? ` of ${site}` : ''}, ${ago(entry.since)}. `, entry.until ? 'Solved.' : 'Not solved yet.'));
}

const FROM_RELEASES = 'A public GitHub repository whose releases have a site.zip, or for web apps with a program, an ldh-app.zip.';
const FROM_BRANCH = 'The branch needs the finished files: those of a website, or an ldh-app.zip for a web app with a program. Each new commit there is a new version.';

/** Where a website comes from. Git servers are only added on the phone: here, their logins would travel. */
function sourceFields(site) {
  const { gitServers } = status;
  const text = (id, value, placeholder) => el('input', { id, value, placeholder, autocapitalize: 'none', autocomplete: 'off', spellcheck: 'false', required: true });
  const repo = text('repo', site?.gitServer ? site.repo.slice(site.repo.indexOf('/') + 1) : site?.repo || '', 'owner/repo');
  const hint = el('p', { class: 'small muted' });
  const branch = el('div', { class: 'stack' }, el('label', { for: 'branch' }, 'Branch'), text('branch', site?.branch || 'ldh'));
  const from = select('from', site?.gitServer || '', [['', 'GitHub releases'], ...gitServers.map((one) => [one.id, one.name])], () => show());
  const show = () => {
    branch.hidden = !from.value;
    hint.textContent = from.value ? FROM_BRANCH : FROM_RELEASES;
  };
  show();
  return [gitServers.length > 0 && [el('label', { for: 'from' }, 'From'), from], el('label', { for: 'repo' }, 'Repository'), repo, branch, hint];
}

/** What the fields above say. A whole address of a repository finds its git server by itself. */
function typedSource() {
  const gitServer = $('from')?.value;
  const repo = $('repo').value.trim();
  return gitServer ? { repo, gitServer, branch: $('branch').value.trim() } : { repo };
}

function addSite() {
  form('Add a website', sourceFields(), 'Install', async () => {
    const added = await send('POST', 'sites', typedSource());
    // There one can watch it arrive.
    if (added.id) goTo('websites', added.id);
    return added;
  });
}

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
    letter(site, asleep()),
    el('div', { class: 'grow' }, site.name, el('div', { class: 'small muted' }, `Port ${site.port}`)),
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

// One website

function overviewCards(site) {
  const free = site.activity === 'idle';
  const mode = { automatic: 'New releases are installed automatically.', ask: 'The phone asks before it installs a new release.', off: "The phone doesn't check for new releases." }[site.updates];
  const checked = [site.checkedAt && `Last checked ${ago(site.checkedAt)}.`, mode].filter(Boolean).join(' ');
  const kinds = { domain: ['website', 'Your own domain'], temporary: ['cloud', 'Temporary address'], local: ['network', "Only on the phone's network"] };
  const numbers = visitors(site);
  return [
    card('Website', 'website',
      site.gitServer ? el('p', {}, site.repo, muted(`Branch ${site.branch}`)) : site.repo ? el('p', {}, el('a', { href: `https://github.com/${site.repo}`, target: '_blank', rel: 'noopener noreferrer' }, site.repo)) : el('p', { class: 'muted' }, 'Nothing is installed yet. Visitors see a welcome page.'),
      site.live ? line('good', `${site.live} is live`, checked, null, asleep() ? 'quiet' : 'good') : site.repo && line('time', 'Not live yet', checked),
      site.diskBytes > 0 && line('storage', `${size(site.diskBytes)} of storage`, 'All versions on the phone'),
      site.versions.filter((version) => version.live && version.warning).map((version) => wrong(version.warning)),
      activity(site),
      el('div', { class: 'row' }, site.repo
        // As on the phone itself: with automatic updates, what it finds is installed.
        ? button('Check now', 'refresh', () => send('POST', `sites/${site.id}/${site.updates === 'automatic' ? 'install' : 'check'}`), { focus: 'check', disabled: !free })
        : button('Set up', null, () => goTo('websites', site.id, 'settings'), { kind: 'primary' }))),
    card('Addresses', 'link',
      site.addresses.map(({ kind, url }) => {
        const [icon, name] = kinds[kind] || ['link', kind];
        return line(icon, name, el('a', { href: url, target: '_blank', rel: 'noopener noreferrer' }, url.replace(/\/$/, '')),
          el('button', { class: 'only', 'aria-label': `Copy ${url}`, 'data-focus': 'copy-' + url, onclick: () => copy(url) }, symbol('copy')));
      }),
      muted(!status.awake ? 'They work when the websites are awake.' : site.addresses.length ? `Port ${site.port} on the phone.` : `Only the phone itself can open it, on port ${site.port}. To open it from elsewhere, look under Settings.`)),
    programCard(site),
    numbers && el('a', { class: 'card', href: `#websites/${site.id}/statistics` }, title('Last 24 hours', 'people'), numbers),
    site.versions.length > 0 && versionsCard(site, free),
  ];
}

/** How the program of a web app is doing. Problems are listed with the website. */
function programCard(site) {
  const { program } = site;
  if (!program) return null;
  const [icon, text, tint] = {
    off: ['program', 'Off', 'quiet'], 'needs-runner': ['warning', 'Needs a Runner', 'warn'], 'needs-settings': ['warning', 'Needs a few settings', 'warn'],
    starting: ['time', 'Starting'], running: ['good', 'Running', 'good'], resting: ['warning', 'It ended, and starts again after a while', 'warn'],
  }[program.state] || ['program', program.state];
  return card('Program', 'program',
    line(icon, text, program.runner && program.state !== 'needs-runner' && `In Runner ${program.runner}${program.runnerVersion ? `, version ${program.runnerVersion}` : ''}`, null, tint),
    !program.signer && muted("This version isn't signed, so nobody can tell if it comes from its makers."),
    program.trial && muted('This version is new. If it fails in its first minute, the one before it comes back, with its data.'));
}

function versionsCard(site, free) {
  // The repository is only worth its space when there is more than one.
  const mixed = new Set(site.versions.map((version) => version.repo)).size > 1;
  const activate = (version) => ask(`Go live with ${version.tag}?`, 'Visitors see it at once. The next new release is installed as usual.', 'Go live',
    () => send('POST', `sites/${site.id}/versions/${encodeURIComponent(version.id)}/activate`, undefined, `${version.tag} is live.`));
  return card('On the phone', 'phone', el('ul', { class: 'stack' }, site.versions.map((version) => el('li', { class: 'line' },
    el('div', { class: 'grow' }, version.tag, muted([mixed && version.repo, `installed ${ago(version.installedAt)}`, version.bytes != null && size(version.bytes)].filter(Boolean).join(', '))),
    version.live ? el('strong', {}, 'Live') : button('Go live', null, () => activate(version), { focus: 'live-' + version.id, disabled: !free })))));
}

const MODES = { automatic: 'Install automatically', ask: 'Ask first', off: "Don't check" };

function siteSettingCards(site) {
  const path = `sites/${site.id}`;
  const change = (changes) => send('PATCH', path, changes);
  const domain = site.addresses.find((address) => address.kind === 'domain');
  const remove = () => ask(`Remove ${site.name}?`, `It goes offline, and its versions are deleted from the phone${site.program ? ', with all the data it has stored' : ''}. The repository stays as it is.`, 'Remove',
    async () => { if (await send('DELETE', path, undefined, 'Removed.')) goTo('websites'); }, 'danger');
  return [
    card('Website', 'website',
      status.gitServers.length ? line(site.gitServer ? 'branch' : 'website', site.repo || 'No repository yet', site.gitServer && `Branch ${site.branch}, with the login ${status.gitServers.find((one) => one.id === site.gitServer)?.name || 'that is gone'}`,
        button('Change', null, () => form('Where it comes from', sourceFields(site), 'Install', () => changeSource(site, typedSource())), { focus: 'site-repo' }))
        : field('site-repo', 'Repository', site.repo || '', { placeholder: 'owner/repo', yes: 'Install', hint: FROM_RELEASES }, (repo) => changeSource(site, { repo: repo.trim() })),
      site.movedTo && renamed(site),
      el('hr'),
      el('h3', {}, 'New releases'),
      radios('New releases', MODES, site.updates, (updates) => change({ updates })),
      // Only web apps with a program are signed.
      (site.allowUnsigned || site.unsigned || site.program) && [el('hr'), unsignedToggle(site, change)]),
    card('Name', 'page',
      field('site-name', 'Name', site.displayName || '', { placeholder: site.repo ? site.repo.split('/').at(-1) : 'New website', maxlength: 60, required: false, hint: 'Only for you. Empty: the name of the repository' }, (displayName) => change({ displayName })),
      muted(`ID ${site.id}. It stays the same, whatever the website or its repository is called.`)),
    card('Addresses', 'link',
      line('website', 'Your own domain', domain ? el('a', { href: domain.url, target: '_blank', rel: 'noopener noreferrer' }, domain.url)
        : status.settings.ownDomain ? ['No address yet. In Cloudflare, add one that leads to ', el('strong', {}, `http://localhost:${site.port}`)] : 'Off. All websites share the tunnel for your domain, under Settings.'),
      toggle('cloud', 'Temporary address', 'For trying it out. Anyone with the address can open the website. It changes with every start.', site.temporaryAddress, (temporaryAddress) => change({ temporaryAddress })),
      toggle('network', 'Local network', 'Other devices on the same network can open this website.', site.localNetwork, (localNetwork) => change({ localNetwork })),
      site.localNetwork && httpsRows(site, change)),
    card('Web server', 'network',
      // A program decides by itself what it answers.
      !site.program && toggle('page', 'Single-page app', 'Unknown addresses show the start page instead of "not found".', site.singlePageApp, (singlePageApp) => change({ singlePageApp })),
      field('site-port', 'Port', String(site.port), { type: 'number', min: 1024, max: 65535, hint: 'If your domain leads to this website, change the port in Cloudflare too.' }, (port) => change({ port: Number(port) }))),
    site.appSettings && card('Settings of the web app', 'program', el('p', { class: 'muted' }, "What the web app wants to know. It's encrypted on the phone."),
      el('div', { class: 'row' }, button('Change them', null, () => editAppSettings(site.id)))),
    el('div', { class: 'row' }, button('Remove this website', null, remove, { kind: 'danger' })),
  ];
}

/** Lets a web app come without a signature. */
function unsignedToggle(site, change) {
  const detail = site.unsigned && !site.allowUnsigned ? `${site.unsigned} has no signature, so it isn't installed.`
    : "For web apps whose makers don't sign them, such as your own while you try things out.";
  return toggle('key', 'Allow unsigned releases', detail, site.allowUnsigned, (on) => {
    if (!on) return change({ allowUnsigned: false });
    ask('Allow unsigned releases?', 'A signature proves that a new version comes from the same people as the one before. Without it, anybody who gets into the repository can run their program on the phone, and in its network. Only do this if it\u2019s yours, or if you trust it.',
      'Allow', () => change({ allowUnsigned: true }));
    // The switch jumps back until there is a yes.
    return false;
  });
}

/** HTTPS for the local network. Certificates are only added on the phone: here, their keys would travel. */
function httpsRows(site, change) {
  const { certificates } = status;
  if (!certificates.length) return line('key', 'HTTPS', 'Off. It needs a certificate first: on the phone, under Connect.');
  const chosen = certificates.find((one) => one.id === site.certificate);
  const pick = select('site-certificate', chosen?.id || '', [...(chosen ? [] : [['', 'Choose one']]), ...certificates.map((one) => [one.id, one.name])],
    async (event) => { if (!event.target.value || !await change({ certificate: event.target.value, https: true })) { shown = ''; render(); } });
  return [
    toggle('key', 'HTTPS', 'Encrypts the connections on the local network. Other devices then need the address with https. The tunnels go on as before.', site.https,
      (https) => change(https ? { https, certificate: (chosen || certificates[0]).id } : { https })),
    site.https && [
      el('label', { for: 'site-certificate' }, 'Certificate'), pick,
      chosen && certificateDetails(chosen),
      field('site-https-port', 'Port for HTTPS', String(site.httpsPort), { type: 'number', min: 1024, max: 65535, hint: 'Only for the local network.' }, (port) => change({ httpsPort: Number(port) })),
    ],
  ];
}

function certificateDetails(one) {
  if (!one.fingerprint) return wrong("The phone can't read this certificate anymore. Replace it there.");
  const until = new Date(one.expiresAt).toLocaleDateString('en-US', { year: 'numeric', month: 'short', day: 'numeric' });
  return muted(`Valid for ${one.names.join(', ') || 'no address'}, ${one.expiresAt < status.time ? 'expired' : 'until'} ${until}. SHA-256 fingerprint: `, el('span', { class: 'code' }, one.fingerprint));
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
      one.type === 'choice' ? select(id, one.value ?? '', [...(one.value == null ? [['', 'Choose one']] : []), ...one.choices.map((text) => [text, text])])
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
