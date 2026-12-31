'use strict';
// The page "Settings". Uses the parts from app.js.

function settingCards() {
  return [browserCard(), phoneCard(), domainCard(), certificatesCard(), gitCard(), appCard(), runnersCard(), logCard(), backupCard()];
}

/** The only card that isn't about the phone. */
function browserCard() {
  const choose = (name) => { look.choose(name); shown = ''; render(); };
  return card('This browser', 'screen',
    line('look', 'Look', 'Auto follows this device'),
    choices('segments', 'Look', LOOKS, look.chosen, choose),
    el('div', { class: 'row' }, button('Sign out', null, signOut)));
}

const setting = (icon, text, name, detail) => toggle(icon, text, detail, status.settings[name], (on) => send('PATCH', 'settings', { [name]: on }));

function phoneCard() {
  return card('General', 'settings',
    setting('power', 'Start with the phone', 'startWithPhone', 'After a restart, the websites come back by themselves, unless somebody stopped them. So does this page.'),
    setting('statistics', 'Statistics', 'statistics', 'Counts visits and what LazyDroidHost needs, on the phone only and without storing who visited.'));
}

function domainCard() {
  const { domain, settings, connection } = status;
  // The phone refuses a token that came without encryption.
  const encrypted = location.protocol === 'https:';
  const state = { off: ['Off'], connecting: ['Connecting', 'time'], connected: ['Connected', 'good', 'good'], problem: ['Not connected', 'warning', 'warn'] }[domain.state] || [domain.state];
  return card('My own domain', 'cloud',
    connection.cloudflare
      ? muted("You're connected through this tunnel. To switch it off or change its token, use the phone or its local network.")
      : [
        setting('website', 'Switched on', 'ownDomain', 'One Cloudflare Tunnel for all websites.'),
        line('key', settings.hasTunnelToken ? 'Token saved' : 'No token yet', !encrypted && 'Turn on HTTPS for this page, or enter it on the phone.',
          encrypted && button(settings.hasTunnelToken ? 'Change' : 'Enter', null, editToken, { focus: 'token' })),
      ],
    settings.ownDomain && el('span', { class: 'state' }, state[1] && symbol(state[1], state[2]), state[0]),
    domain.problem && wrong(domain.problem),
    domain.routes.map((route) => line('link', siteOf(route.site)?.name || route.service, el('a', { href: route.address, target: '_blank', rel: 'noopener noreferrer' }, route.address))));
}

/** Only to look at. Their keys are secret, so they are added and replaced on the phone. */
function certificatesCard() {
  const { certificates } = status;
  const users = (one) => [...one.sites.map((id) => siteOf(id)?.name || 'Website'), ...(one.admin ? ['this page'] : [])];
  return card('Certificates', 'key',
    muted('For HTTPS on the local network. Add and replace them on the phone, under Connect.'),
    certificates.map((one) => [line('page', one.name, users(one).length ? `Used by ${users(one).join(', ')}` : 'Not in use'), certificateDetails(one)]));
}

/** Only to look at, for the same reason. */
function gitCard() {
  const { gitServers } = status;
  const logins = { 'ssh-key': 'SSH key', password: 'Password or token', none: 'No login' };
  const users = (one) => one.sites.map((id) => siteOf(id)?.name || 'Website');
  return card('Git servers', 'branch',
    muted('For websites from private repositories, or from other places than GitHub. Add them and their logins on the phone, under Settings.'),
    gitServers.map((one) => [
      line('branch', one.name, `${logins[one.login] || one.login}. ${users(one).length ? `Used by ${users(one).join(', ')}` : 'Not in use'}.`,
        one.publicKey && button('Copy public key', 'copy', () => copy(one.publicKey), { focus: 'git-' + one.id })),
      !one.ready && wrong("Its login isn't on the phone. Somebody has to enter it there again."),
    ]));
}

function appCard() {
  const { app, settings } = status;
  return card(`LazyDroidHost ${app.version}`, 'update',
    app.update.problem && wrong(app.update.problem),
    app.update.activity === 'checking' ? working('Looking for a new version', null)
      : app.update.available ? el('p', {}, `${app.update.available} is ready, see above.`)
        : app.update.checkedAt && muted(`This is the newest version. Last checked ${ago(app.update.checkedAt)}.`),
    el('div', { class: 'row' }, button('Check now', 'refresh', checkApp, { focus: 'app-check', disabled: app.update.activity !== 'idle' })),
    el('h3', {}, 'New versions'),
    radios('New versions', MODES, settings.appUpdates, (appUpdates) => send('PATCH', 'settings', { appUpdates })),
    settings.appUpdates === 'automatic' && !app.update.alone && muted("This phone can't update the app by itself, so it asks first."));
}

/** The small apps in which web apps run. The first install is always up to somebody at the phone. */
function runnersCard() {
  const { runners, runnerUpdates } = status;
  if (!runners.length) return null;
  return card('Runners', 'program',
    muted('Small apps on the phone in which web apps run, away from the rest of it. They come with LazyDroidHost.'),
    runners.map((one) => {
      const old = one.version < runnerUpdates.newest;
      return line(old ? 'update' : 'good', `Runner ${one.number}, version ${one.version}${old ? ', needs an update' : ''}`,
        one.sites.map((id) => siteOf(id)?.name || 'Website').join(', ') || 'No web app in it', null, old ? 'warn' : 'good');
    }),
    runnerUpdates.outdated.length ? muted('See above.') : muted('All of them are up to date.'),
    runnerUpdates.problem && wrong(runnerUpdates.problem));
}

function checkApp() {
  asked = { at: Date.now(), before: status.app.update.checkedAt };
  send('POST', 'app/check');
}

function logCard() {
  const { settings } = status;
  const days = (label, name, some) => choices('chips', label,
    // It can be any number, for example from ldh. A space, because a browser would otherwise put numbers first.
    Object.fromEntries([...new Set([...some, settings[name]])].sort((a, b) => a - b).map((one) => [`${one} days`, one === 0 ? 'Off' : `${one} day${one === 1 ? '' : 's'}`])),
    `${settings[name]} days`, (chosen) => send('PATCH', 'settings', { [name]: parseInt(chosen, 10) }));
  return card('Logs', 'log',
    el('h3', {}, 'Keep the log of the app for'), days('Log of the app', 'appLogDays', [7, 30, 90]),
    el('h3', {}, 'Keep the logs of the websites for'), days('Logs of the websites', 'siteLogDays', [0, 1, 7, 30, 90]),
    muted('Each one has up to 2 MB, so that of a busy website may not go back that far.'));
}

function backupCard() {
  return card('Backup', 'save',
    el('p', { class: 'muted' }, "A file with your websites, their ports and all settings. The token for your own domain, the logins for git servers, certificates and the admin page aren't in it."),
    el('div', { class: 'row' }, button('Save to a file', null, saveBackup), button('Restore', null, restoreBackup)));
}

function editToken() {
  form('Tunnel token', [
    el('label', { for: 'token' }, 'Token or install command from Cloudflare'),
    el('input', { id: 'token', type: 'password', autocomplete: 'off', required: true }),
  ], 'Save', () => send('PATCH', 'settings', { tunnelToken: $('token').value }, 'Saved.'));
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
