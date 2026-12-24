// All choices in one place.
import { api, device, base64, onPhone } from './phone.js';
import { h, btn, act, ask, say, count, money, when, day, dateOf, field, filePicker } from './ui.js';
import { SIZE, sizeOf } from './today.js';

const PROVIDER = { gemini: 'Gemini (free key)', gemini_paid: 'Gemini (paid key)', openrouter: 'OpenRouter', openai: 'OpenAI', anthropic: 'Anthropic' };
const ROLE = { READ: 'Reads the pages', LOOK: 'Reads doubtful questions again', FIRST: 'Solves first', SECOND: 'Solves second', JUDGE: 'Settles disagreements' };
const set = (name, value) => api('set', { name, value });

function daily(s, again) {
  const size = sizeOf(s.goals), seg = h('div.seg', Object.entries(SIZE).map(([k, [a, b, g]]) => btn([a, h('br'), h('span.small', b)], act(async () => { for (const [n, v] of Object.entries(g)) await set('goal.' + n, String(v)); say(`Daily goal: ${a.toLowerCase()}`); }, again), '', { 'aria-pressed': String(size === k) })));
  const num = (label, name, now) => field(label, h('input', { type: 'number', inputmode: 'numeric', min: 0, max: 300, value: String(now), onchange: act(async e => { await set('goal.' + name, e.target.value); say('Saved'); }) }));
  const pause = [['1', 'Today'], ['3', '3 days'], ['7', '7 days'], ['14', '14 days']];
  return [h('h2', { style: 'margin-top:0' }, 'Daily goal'), h('div.card', seg, h('p.small.soft', { style: 'margin-top:10px' }, 'Five answers always keep the day, whatever the goal is. When many old questions are due, the app gives fewer new ones.'),
    h('details', h('summary', 'Set exact numbers'), h('div.two', num('New questions', 'new', s.goals.new), num('Old questions, at most', 'cap', s.goals.cap), num('Daily test', 'test', s.goals.test), num('Review desk', 'desk', s.goals.desk)),
      field('How well to remember', h('select', { onchange: act(async e => { await set('goal.recall', e.target.value); say('Saved'); }) }, [[80, '80%: covers the most questions'], [85, '85%: a good balance'], [90, '90%: more repetition, fewer new questions']].map(([v, t]) => h('option', { value: String(v), selected: s.goals.recall === v }, t))))),
    h('details', h('summary', s.pausedUntil ? `Paused until ${day(dateOf(s.pausedUntil))}` : 'Ill or travelling? Pause'), h('p.soft', 'Your streak waits and no reminders come.'), h('div.actions', pause.map(([n, t]) => btn(t, act(async () => { await api('pauseDays', { days: +n }); await device('refresh'); say('Paused'); }, again))), s.pausedUntil && btn('End the pause', act(async () => { await api('pauseDays', { days: 0 }); await device('refresh'); say('Welcome back'); }, again), 'main'))))];
}

function exam(s, again) {
  const name = h('input', { value: s.own['exam.name'] ?? '', placeholder: '51st BCS' }), date = h('input', { type: 'date', value: s.own['exam.date'] ?? '' });
  return [h('h2', 'Next exam'), h('div.card', h('div.two', field('Name', name), field('Date', date)), h('p.small.soft', { style: 'margin-top:10px' }, 'Every learned question comes back at least once before this day.'), h('div.actions', btn('Save', act(async () => { await set('exam.name', name.value); await set('exam.date', date.value); say('Saved'); }, again)), s.own['exam.date'] && btn('Remove', act(async () => { await set('exam.name', ''); await set('exam.date', ''); }, again), 'plain')))];
}

function reminders(s, help, again) {
  const save = (name, value) => act(async () => { await set(name, value()); await device('refresh'); say('Saved'); }, again);
  const on = h('input', { type: 'checkbox', checked: s.own['remind.on'] !== '0', onchange: () => save('remind.on', () => on.checked ? '' : '0')() });
  const time = h('input', { type: 'time', value: s.usual, onchange: () => save('remind.time', () => time.value)() });
  const pop = h('input', { type: 'checkbox', checked: s.own['pop.on'] === '1', onchange: act(async () => { if (pop.checked && help && !help.overlay) { say('Allow “Display over other apps” on the next screen, then come back.'); await device('askOverlay'); } await set('pop.on', pop.checked ? '1' : ''); await device('refresh'); }, again) });
  const from = h('input', { type: 'time', value: s.own['pop.from'] ?? '09:00', onchange: () => save('pop.from', () => from.value)() }), to = h('input', { type: 'time', value: s.own['pop.to'] ?? '22:00', onchange: () => save('pop.to', () => to.value)() });
  const need = help && [['notices', 'Notifications', 'askNotices', 'Needed for reminders.'], ['battery', 'No battery limit', 'askBattery', 'Otherwise the phone may silence the app after a while.'], pop.checked && ['overlay', 'Display over other apps', 'askOverlay', 'Needed for pop-up questions.']].filter(Boolean);
  return [h('h2', 'Reminders'), h('div.card', h('label.tick', on, h('span', 'Remind me every day')), on.checked && field(s.own['remind.time'] ? 'At' : 'At (your usual time, change it if you like)', time),
    h('label.tick', { style: 'margin-top:14px' }, pop, h('span', 'Pop-up questions after a missed goal', h('br'), h('span.small.soft', 'One short question at a time, at random moments the next day. You can always close it. Finishing the day’s sheet clears them.'))), pop.checked && h('div.two', field('Not before', from), field('Not after', to)),
    need && [h('p', { style: 'margin:16px 0 4px' }, h('b', 'So they really arrive')), need.map(([k, t, go, why]) => h('div.row.check', h('span', (help[k] ? '✓ ' : '') + t, !help[k] && h('span.small.soft', h('br'), why)), !help[k] && btn('Allow', act(() => device(go), again)))),
      h('p.small.soft', { style: 'margin-top:10px' }, 'On realme also open Settings, Apps, Auto launch, and switch Job Prep on. The phone does not let an app do this for you.'), h('div.actions', btn('Send a test reminder', act(async () => { await device('testNotice'); say('It should arrive within a minute. You can leave the app.'); })), help.pin && btn('Put the widget on my home screen', act(() => device('pinWidget'))))])];
}

export async function settings(go) {
  const [s, backups, folderName] = await Promise.all([api('settings'), api('backups'), device('folder')]), helpers = await device('helpers');
  const again = () => go(true);
  const keyRow = k => {
    const input = h('input', { type: 'password', autocomplete: 'off', autocapitalize: 'off', spellcheck: 'false', placeholder: k.end ? `Saved, ends in ${k.end}` : 'Paste key' });
    return h('div', { style: 'margin-bottom:14px' }, field(PROVIDER[k.provider], input), h('div.actions', { style: 'margin-top:8px' },
      h('button', { type: 'button', onclick: act(async () => { if (!input.value.trim()) throw new Error('Paste the key first.'); await api('setKey', { provider: k.provider, key: input.value }); say('Key saved on this phone'); }, again) }, 'Save'),
      k.end && h('button', { type: 'button', onclick: act(async () => { const r = await api('testKey', { provider: k.provider }); say(`Works: ${r.model} answered`); }) }, 'Test'),
      k.end && h('button.danger', { type: 'button', onclick: act(async () => { await api('setKey', { provider: k.provider, key: null }); say('Key removed'); }, again) }, 'Remove')));
  };
  const limit = h('input', { type: 'number', step: '0.5', min: 0, value: s.limit, inputmode: 'decimal' });
  const modelRow = role => {
    const own = s.models[role + '.own'], now = s.models[role]?.split('|') ?? [], p = h('select', Object.entries(PROVIDER).map(([v, t]) => h('option', { value: v, selected: v === now[0] }, t))), m = h('input', { value: now[1] ?? '', autocapitalize: 'off', spellcheck: 'false' });
    return h('div', { style: 'margin-bottom:16px' }, h('b', ROLE[role]), !now.length && h('p.small.soft', 'Not used: add a second key, for example OpenRouter.'), p, h('div', { style: 'height:8px' }), m, h('div.actions', { style: 'margin-top:8px' }, h('button', { type: 'button', onclick: act(async () => { await api('set', { name: 'model.' + role, value: p.value + '|' + m.value }); say('Saved'); }, again) }, 'Save'), own && h('button', { type: 'button', onclick: act(() => api('set', { name: 'model.' + role, value: '' }), again) }, 'Use the usual one')));
  };
  async function restore(offer) {
    const i = await offer(), s = await api('home');
    const how = s.questions === 0 ? 'replace' : await ask(`Backup from ${when(i.time)}`, `It holds ${count(i.questions, 'question')} from ${count(i.exams, 'exam')}. Your phone has ${count(s.questions, 'question')} now, and they are backed up first.`, [['Add to what I have', 'merge', 'main'], ['Replace everything', 'replace', 'danger'], ['Cancel', '']]);
    if (!how) return;
    say(`Done. You now have ${count(await api('restore', { merge: how === 'merge' }), 'question')}.`); await go(true);
  }
  return [h('button.plain.back', { type: 'button', onclick: () => location.hash = 'today' }, '‹ Back'), h('h1', 'Settings'),
    daily(s, again), exam(s, again), reminders(s, helpers, again),
    h('h2', 'AI keys'),
    h('div.card', h('p', 'Keys stay on this phone, locked by Android. They are never put in a backup.'), h('label.button.wide', 'Import keys from a JSON file', filePicker('.json,application/json,text/plain', false, async ([f]) => { const r = await api('importKeys', { text: await f.text() }); say(`Saved: ${r.saved.map(p => PROVIDER[p]).join(', ')}` + (r.extra ? '. Only one key per company is used.' : '')); await again(); })), h('div', { style: 'height:14px' }), s.keys.slice(0, 3).map(keyRow), h('details', { open: s.keys.slice(3).some(k => k.end) }, h('summary', 'Other companies'), s.keys.slice(3).map(keyRow))),
    h('h2', 'Cost'),
    h('div.card', h('div.row', h('span', 'Spent this month'), h('b.num', money(s.spent))), field('Stop when a month reaches (US dollars)', limit), h('div.actions', { style: 'margin-top:8px' }, h('button', { type: 'button', onclick: act(async () => { await api('set', { name: 'limit', value: limit.value }); say('Limit saved'); }, again) }, 'Save limit')),
      s.freeToday > 0 && h('p.small.soft', { style: 'margin-top:12px' }, `${count(s.freeToday, 'free Gemini request')} used today`),
      s.usage.length > 0 && h('details', h('summary', 'Last 30 days'), s.usage.map(u => h('div.row.small', h('span', `${u.model} (${count(u.requests, 'request')})`), h('span.num', u.cost ? money(u.cost) : 'free'))))),
    h('h2', 'Backup'),
    h('div.card', h('p', s.lastBackup ? `Last backup: ${when(s.lastBackup)}.` : 'No backup yet.', ' One is made after every import and once a day. The last 15 are kept.'),
      onPhone && h('p.small.soft', folderName ? `Also copied to your folder “${folderName}”.` : 'Choose a folder too. Backups kept only inside the app are lost if you uninstall it.'),
      h('div.actions', h('button.main', { type: 'button', onclick: act(async () => say(await api('backupNow') ?? 'Backup made and checked'), again) }, 'Back up now'),
        onPhone && h('button', { type: 'button', onclick: act(async () => { if (await device('saveCopy')) say('Copy saved'); }) }, 'Save a copy to Google Drive'),
        onPhone && h('button', { type: 'button', onclick: act(async () => { if (await device('pickFolder')) say('Folder chosen. Backups go there too.'); }, again) }, folderName ? 'Change folder' : 'Choose a folder')),
      h('details', h('summary', 'Restore'), h('label.button.wide', { style: 'margin-bottom:12px' }, 'Choose a backup file', filePicker('.zip,application/zip,application/octet-stream', false, async ([f]) => restore(async () => api('offer', { data: await base64(f) })))),
        backups.map(b => h('div.row', { style: 'margin-bottom:8px' }, h('span', when(b.time), h('br'), h('span.small.soft', count(b.questions, 'question'))), h('button', { type: 'button', onclick: act(() => restore(() => api('offerOwn', { name: b.name }))) }, 'Restore'))))),
    h('details', h('summary', 'Which AI does what'), h('p.small.soft', 'The app chooses by itself from your keys. Change this only if a model stops working.'), Object.keys(ROLE).map(modelRow)),
    h('p.small.soft', { style: 'margin-top:20px' }, 'Job Prep ', (await device('version')) ?? 'on a computer')
  ];
}
