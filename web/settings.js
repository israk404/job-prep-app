// All choices, on a few small pages.
import { api, device, base64, onPhone } from './phone.js';
import { h, btn, act, ask, say, count, money, when, day, dateOf, field, filePicker } from './ui.js';
import { SIZE, sizeOf } from './today.js';
import { APPS, useApp, handOver } from './askai.js';
import { rulesLine } from './rules.js';

const ROLE = { READ: 'Reads the pages', LOOK: 'Reads doubtful questions again', FIRST: 'Solves the questions', SECOND: 'Gives a second opinion', JUDGE: 'Decides when the two differ' };
/** The best AI there is a key for also writes. */
const roleOf = (j, jobs) => ROLE[j.role] + (j.role === (jobs.some(x => x.role === 'JUDGE' && x.now) ? 'JUDGE' : 'SECOND') ? ', writes notes, new questions and written answers' : '');
/** While the strong lock is on, a smaller goal starts a day later. */
const set = async (name, value) => { const s = await api('set', { name, value }); if (s.later) setTimeout(() => say(`This makes the day easier, so it starts ${when(s.later)}. You can cancel it under Rules.`), 100); return s; };
const back = (to = 'settings') => btn('‹ Back', () => location.hash = to, 'plain back');

export async function settings(go, page, part) {
  const [s, r] = await Promise.all([api('settings'), page ? null : api('rules')]), again = () => go(true);
  if (r) s.line = rulesLine(r);
  return await ({ goal, reminders, ai, aiupdate, backup }[page] ?? menu)(s, again, part);
}

async function menu(s) {
  const goal = [SIZE[sizeOf(s.goals)]?.[0] ?? 'Your own numbers', s.own['exam.date'] && `${s.own['exam.name'] || 'exam'} on ${day(s.own['exam.date'])}`].filter(Boolean).join(', ');
  const row = (label, state, to) => btn([h('span.grow', label, h('br'), h('span.small.soft', state)), h('span.soft', { 'aria-hidden': 'true' }, '›')], () => location.hash = to, 'folder tall');
  return [btn('‹ Back', () => location.hash = 'today', 'plain back'), h('h1', 'Settings'), h('div.lines',
    row('Daily goal and exam', s.pausedUntil ? `Paused until ${day(dateOf(s.pausedUntil))}` : goal, 'settings/goal'),
    row('Reminders and widget', s.own['remind.on'] === '0' ? 'Off' : `Every day at ${clock(s.usual)}` + (s.own['pop.on'] === '1' ? ', with pop-up questions' : ''), 'settings/reminders'),
    row('Rules', s.line === 'Off' ? 'Questions before Facebook opens, milestones, alarm' : s.line, 'rules'),
    row('AI', s.keys.some(k => k.end) ? `${money(s.spent)} spent this month` : 'No key yet', 'settings/ai'),
    row('Backup', s.lastDrive ? `Google Drive: ${when(s.lastDrive)}` : 'Not saved to Google Drive yet', 'settings/backup'),
    row('Everything this app can do', 'All functions, each with a way to open it', 'features')),
    h('p.small.soft', { style: 'margin:20px 0 0' }, 'Job Prep ', (await device('version')) ?? 'on a computer'),
    onPhone && btn('Something does not work? Copy a report', act(async () => { await device('report'); say('Copied. Paste it in your chat with Claude and write what went wrong.'); }), 'plain quiet')];
}
const clock = t => { const [a, b] = t.split(':').map(Number); return new Date(2020, 0, 1, a, b).toLocaleTimeString('en', { hour: 'numeric', minute: '2-digit' }); };

// ---- daily goal and exam ----

function goal(s, again) {
  const size = sizeOf(s.goals), seg = h('div.seg', Object.entries(SIZE).map(([k, [a, b, g]]) => btn([a, h('br'), h('span.small', b)], act(async () => { for (const [n, v] of Object.entries(g)) await set('goal.' + n, String(v)); say(`Daily goal: ${a.toLowerCase()}`); }, again), '', { 'aria-pressed': String(size === k) })));
  const num = (label, name, now) => field(label, h('input', { type: 'number', inputmode: 'numeric', min: 0, max: 300, value: String(now), onchange: act(async e => { await set('goal.' + name, e.target.value); say('Saved'); }) }));
  const pause = [['1', 'Today'], ['3', '3 days'], ['7', '7 days'], ['14', '14 days']];
  const name = h('input', { value: s.own['exam.name'] ?? '', placeholder: 'Bank officer' }), date = h('input', { type: 'date', value: s.own['exam.date'] ?? '' });
  return [back(), h('h1', 'Daily goal and exam'), h('div.card', seg, h('p.small.soft', { style: 'margin-top:10px' }, 'Five answers always keep the day, whatever the goal is. When many old questions are due, the app gives fewer new ones.'),
    h('details', h('summary', 'Set exact numbers'), h('div.two', num('New questions', 'new', s.goals.new), num('Old questions, at most', 'cap', s.goals.cap), num('Daily test', 'test', s.goals.test), num('Review desk', 'desk', s.goals.desk))),
    h('details', { open: !!s.pausedUntil }, h('summary', s.pausedUntil ? `Paused until ${day(dateOf(s.pausedUntil))}` : 'Ill or travelling? Pause'), h('p.soft', 'Your streak waits and no reminders come.'), h('div.actions', pause.map(([n, t]) => btn(t, act(async () => { await api('pauseDays', { days: +n }); await device('refresh'); say('Paused'); }, again))), s.pausedUntil && btn('End the pause', act(async () => { await api('pauseDays', { days: 0 }); await device('refresh'); say('Welcome back'); }, again), 'main')))),
    h('h2', 'Next exam'), h('div.card', h('div.two', field('Name', name), field('Date', date)), h('p.small.soft', { style: 'margin-top:10px' }, 'Every learned question comes back at least once before this day.'), h('div.actions', btn('Save', act(async () => { await set('exam.name', name.value); await set('exam.date', date.value); await device('refresh'); say('Saved'); }, again), 'main'), s.own['exam.date'] && btn('Remove', act(async () => { await set('exam.name', ''); await set('exam.date', ''); await device('refresh'); }, again), 'plain')))];
}

// ---- reminders and widget ----

async function reminders(s, again) {
  const help = await device('helpers');
  const save = (name, value) => act(async () => { await set(name, value()); await device('refresh'); say('Saved'); }, again);
  const on = h('input', { type: 'checkbox', checked: s.own['remind.on'] !== '0', onchange: () => save('remind.on', () => on.checked ? '' : '0')() });
  const time = h('input', { type: 'time', value: s.usual, onchange: () => save('remind.time', () => time.value)() });
  const pop = h('input', { type: 'checkbox', checked: s.own['pop.on'] === '1', onchange: act(async () => { if (pop.checked && help && !help.overlay) { say('Allow “Display over other apps” on the next screen, then come back.'); await device('askOverlay'); } await set('pop.on', pop.checked ? '1' : ''); await device('refresh'); }, again) });
  const from = h('input', { type: 'time', value: s.own['pop.from'] ?? '09:00', onchange: () => save('pop.from', () => from.value)() }), to = h('input', { type: 'time', value: s.own['pop.to'] ?? '22:00', onchange: () => save('pop.to', () => to.value)() });
  const need = help && [['notices', 'Notifications', 'askNotices', 'Needed for reminders.'], ['battery', 'No battery limit', 'askBattery', 'Otherwise the phone may silence the app after a while.'], pop.checked && ['overlay', 'Display over other apps', 'askOverlay', 'Needed for pop-up questions.']].filter(Boolean);
  return [back(), h('h1', 'Reminders and widget'), h('div.card', h('label.tick', on, h('span', 'Remind me every day')), on.checked && field(s.own['remind.time'] ? 'At' : 'At (your usual time, change it if you like)', time),
    h('label.tick', { style: 'margin-top:14px' }, pop, h('span', 'Pop-up questions after a missed goal', h('br'), h('span.small.soft', 'One short question at a time, at random moments the next day. You can always close it. Finishing the day’s sheet clears them. Under Rules you can make them strict.'))), pop.checked && h('div.two', field('Not before', from), field('Not after', to))),
    need && [h('h2', 'So they really arrive'), h('div.card', need.map(([k, t, go, why]) => h('div.row.check', h('span', (help[k] ? '✓ ' : '') + t, !help[k] && h('span.small.soft', h('br'), why)), !help[k] && btn('Allow', act(() => device(go), again)))),
      h('p.small.soft', { style: 'margin-top:10px' }, 'On realme also open Settings, Apps, Auto launch, and switch Job Prep on. The phone does not let an app do this for you.'), h('div.actions', btn('Send a test reminder', act(async () => { await device('testNotice'); say('It should arrive within a minute. You can leave the app.'); }))))],
    h('h2', 'Widget for your home screen'), h('div.card', h('p', 'It shows your streak, the days to your exam, what is left for today, and one question you missed with its answer. Tap the round arrow on it for another question.'), help?.pin && btn('Put it on my home screen', act(() => device('pinWidget')), 'main'), h('p.small.soft', { style: 'margin-top:10px' }, 'Or hold an empty place on your home screen and choose Widgets, Job Prep. Make it taller to see the question.'))];
}

// ---- AI ----

const priced = m => m.free ? 'free' : `$${m.input.toFixed(2)} in, $${m.output.toFixed(2)} out per million tokens`;

function ai(s, again) {
  const keyRow = k => {
    const input = h('input', { type: 'password', autocomplete: 'off', autocapitalize: 'off', spellcheck: 'false', placeholder: k.end ? 'Paste a new key' : 'Paste key', 'aria-label': k.name });
    return h('details.keyrow', { open: !k.end && !s.keys.some(x => x.end) && k.provider === 'gemini' }, h('summary', h('span.grow', k.name), h('span.small.soft', k.end ? `✓ saved, ends in ${k.end}` : 'no key')), input, k.address && h('p.small.soft', `This key is sent to ${new URL(k.address).host}.`), !k.end && k.page && h('p.small.soft', { style: 'margin:6px 0 0' }, `You get a key at ${k.page.replace(/^https?:\/\//, '')}`), h('div.actions', { style: 'margin-top:10px' },
      btn('Save', act(async () => { if (!input.value.trim()) throw new Error('Paste the key first.'); await api('setKey', { provider: k.provider, key: input.value }); say('Key saved on this phone'); }, again)),
      k.end && btn('Test', act(async () => { const r = await api('testKey', { provider: k.provider }); say(`Works: ${r.model} answered`); })),
      k.end && btn('Remove', act(async () => { await api('setKey', { provider: k.provider, key: null }); say('Key removed'); }, again), 'danger')));
  };
  const shown = s.keys.filter((k, i) => i < 3 || k.end || k.address), more = s.keys.filter(k => !shown.includes(k)), names = Object.fromEntries(s.keys.map(k => [k.provider, k.name]));
  const limit = h('input', { type: 'number', step: '0.5', min: 0, value: s.limit, inputmode: 'decimal' });
  const app = s.own['ask.app'] ?? 'chatgpt', apps = h('div.seg', Object.entries(APPS).map(([k, t]) => btn(k === 'other' ? 'Other' : t, act(async () => { await set('ask.app', k); useApp(k); say(k === 'other' ? 'Your phone will ask which app' : `The button opens ${t} now`); }, again), '', { 'aria-pressed': String(app === k) })));
  const own = s.ai.jobs.filter(j => j.own);
  return [back(), h('h1', 'AI'),
    h('h2', 'Keys'), h('div.card', h('p.small.soft', 'Keys stay on this phone, locked by Android. They are never put in a backup.'), shown.map(keyRow), more.length > 0 && h('details', h('summary', 'Other companies'), more.map(keyRow)), h('label.button.wide', { style: 'margin-top:6px' }, 'Import keys from a JSON file', filePicker('.json,application/json,text/plain', false, async ([f]) => { const r = await api('importKeys', { text: await f.text() }); say(`Saved: ${r.saved.map(p => names[p]).join(', ')}` + (r.extra ? '. Only one key per company is used.' : '')); await again(); }))),
    h('h2', 'Models'), h('div.card', h('p.small.soft', `The list is from ${day(s.ai.date)}. The app chooses by your keys.`), h('div.lines', s.ai.jobs.map(j => h('div.plainline', h('span.small.soft', roleOf(j, s.ai.jobs)), h('br'), j.now ? h('b', j.now.model) : 'Not used, add a second key', j.now && h('span.small.soft', h('br'), `${j.now.company}, ${priced(j.now)}`)))),
      own.length > 0 && h('p.small.soft', { style: 'margin-top:12px' }, `You chose ${own.length === 1 ? 'one of them' : 'some of them'} yourself in an earlier version. `, btn('Use the list instead', act(async () => { for (const j of own) await set('model.' + j.role, ''); say('The app chooses from the list again'); }, again), 'inline')),
      h('div.actions', btn('Update the models', () => location.hash = 'settings/aiupdate', 'main'))),
    h('h2', 'Cost'), h('div.card', h('div.row', h('span', 'Spent this month'), h('b.num', money(s.spent))), field('Stop when a month reaches (US dollars)', limit), h('div.actions', { style: 'margin-top:8px' }, btn('Save limit', act(async () => { await set('limit', limit.value); say('Limit saved'); }, again))),
      s.freeToday > 0 && h('p.small.soft', { style: 'margin-top:12px' }, `${count(s.freeToday, 'free Gemini request')} used today`),
      s.usage.length > 0 && h('details', h('summary', 'Last 30 days'), s.usage.map(u => h('div.row.small', h('span', `${u.model} (${count(u.requests, 'request')})`), h('span.num', u.cost ? money(u.cost) : 'free'))))),
    h('h2', 'The “Ask” button'), h('div.card', h('p.small.soft', 'Under every answered question. It opens this app with the question and its options, and needs no key.'), apps)];
}

/** Words that are easy to misread. A model that is to read pages has to copy them from a picture first. */
const SAMPLE = ['ক্ষুদ্রান্ত্র ও বৃহদান্ত্রের কাজ কী?', 'নিচের কোন বানানটি শুদ্ধ? মুমূর্ষু, শুশ্রূষা', 'বঙ্গদর্শন পত্রিকার সম্পাদক বঙ্কিমচন্দ্র চট্টোপাধ্যায়', 'রাষ্ট্রপতি, স্বাধীনতা, মন্ত্রিপরিষদ, জ্যৈষ্ঠ', 'ধ্বনিতত্ত্ব, রূপতত্ত্ব, বাক্যতত্ত্ব, অর্থতত্ত্ব', 'তৃষ্ণার্ত ব্রাহ্মণ জ্ঞানপিপাসু উচ্ছ্বসিত'];
async function sample() {
  await document.fonts.load('400 28px "Hind Siliguri"', 'ক');
  const c = document.createElement('canvas'), g = c.getContext('2d'); c.width = 900; c.height = 380;
  g.fillStyle = '#fbfaf6'; g.fillRect(0, 0, c.width, c.height); g.fillStyle = '#222'; g.font = '400 28px "Hind Siliguri"'; g.rotate(.006);
  SAMPLE.forEach((t, i) => g.fillText(t, 36, 60 + i * 52));
  return { sample: SAMPLE.join('\n'), picture: await base64(await new Promise(ok => c.toBlob(ok, 'image/jpeg', .7))) };
}

/** Copy a prompt, ask Claude, paste the JSON: the list of models is up to date again. */
function aiupdate(s, again) {
  const text = h('textarea', { rows: 4, placeholder: 'Or paste the answer here yourself', autocapitalize: 'off', spellcheck: 'false' }), result = h('div', { 'aria-live': 'polite' });
  const read = act(async () => {
    if (!text.value.trim()) throw new Error('Paste Claude’s answer first.');
    result.replaceChildren(h('p.soft', 'Checking the models with their companies, and letting them read a small Bangla test. This can take a minute…')); result.scrollIntoView({ block: 'nearest', behavior: 'smooth' });
    try { result.replaceChildren(...compare(await api('aiOffer', { text: text.value, ...await sample() }), again)); result.scrollIntoView({ block: 'start', behavior: 'smooth' }); } catch (e) { result.replaceChildren(h('p.note.warn', e.message)); }
  });
  text.addEventListener('paste', () => setTimeout(read));
  const paste = act(async () => { const t = onPhone ? await device('paste') : await navigator.clipboard.readText(); if (!t?.trim()) throw new Error('Nothing is copied yet. In Claude, copy the whole answer first.'); text.value = t; await read(); });
  const status = act(async () => { result.replaceChildren(h('p.soft', 'Asking the companies…')); const r = await api('aiCheck'), bad = r.jobs.filter(j => j.state === 'gone'); result.replaceChildren(h('div.note' + (bad.length ? '.warn' : ''), h('p', bad.length ? `No longer offered: ${[...new Set(bad.map(j => j.now.model))].join(', ')}. Get a new list from Claude.` : r.jobs.every(j => !j.now || j.state === 'ok') ? 'All your models are still offered.' : 'The companies could not all be asked. Check your connection and keys.'), r.prices > 0 && h('p', `${count(r.prices, 'price')} brought up to date.`))); });
  return [back('settings/ai'), h('h1', 'Update the AI models'), h('p', 'Models come and go, and prices change. Every few months, or when a model stops working, let Claude look up the best ones for you.'),
    h('ol.steps', h('li', h('b', 'Give Claude the prompt'), h('p.soft', 'It holds your present list and what the app needs. Your keys are not in it.'), h('div.actions', btn('Copy it and open Claude', act(async () => { const p = await api('aiPrompt'); await handOver('claude', p); say('Copied. If Claude’s box is empty, hold it and paste.'); }), 'main'), btn('Only copy', act(async () => { const p = await api('aiPrompt'); if (onPhone) await device('copy', { text: p }); else await navigator.clipboard.writeText(p); say('The prompt is copied'); })))),
      h('li', h('b', 'Copy Claude’s whole answer and come back'), h('p.soft', 'It should be one block that begins with { and ends with }.'), h('div.actions', btn('Paste the answer', paste, 'main'), h('label.button', 'Choose a JSON file', filePicker('.json,application/json,text/plain', false, async ([f]) => { text.value = await f.text(); await read(); }))), text),
      h('li', h('b', 'Look at the changes'), h('p.soft', 'The app checks every model with its company and lets it read a small Bangla test. Nothing changes until you agree.'), result)),
    h('div.lines', btn([h('span.grow', 'Check my present models'), h('span.soft', 'no AI needed')], status, 'folder'), s.ai.back && btn([h('span.grow', 'Go back to the earlier list')], act(async () => { await api('aiBack'); say('The earlier list is back'); }, again), 'folder'))];
}

const SEAL = { ok: ['✓', 'offered and working'], weak: ['!', 'no other does better, but it makes mistakes'], unknown: ['?', 'could not be checked, there is no key or no connection'], gone: ['✕', 'not offered'] };
function compare(r, again) {
  const changed = r.jobs.filter(j => !j.same), line = m => m ? [h('b', m.model), h('span.small.soft', ` ${m.company}, ${priced(m)}`)] : h('span.soft', 'Not used');
  return [h('h3', changed.length ? `${count(changed.length, 'job')} would change` : 'You already have the best list'), h('div.lines', r.jobs.map(j => h('div.plainline', h('span.small.soft', roleOf(j, r.jobs.map(x => ({ role: x.role, now: x.next })))), h('br'), !j.same && h('span.was', line(j.now), h('br')), line(j.next), j.next && h('span.small.seal.' + (j.state ?? 'unknown'), h('br'), `${(SEAL[j.state] ?? SEAL.unknown)[0]} ${j.why ?? (SEAL[j.state] ?? SEAL.unknown)[1]}` + (j.words ? `, reads ${j.reads} of ${j.words} Bangla words right` : ''))))),
    r.removed.length > 0 && h('p.small.soft', `Left out: ${r.removed.map(x => `${x.model} (${x.why})`).join(', ')}.`),
    r.weak.length > 0 && h('p.small.soft', `Not used for reading: ${r.weak.map(x => `${x.model} (${x.reads} of ${x.words} Bangla words right)`).join(', ')}.`),
    r.companies.length > 0 && h('div.note.warn', h('b', 'New company'), r.companies.map(c => h('p', `${c.name}. Its key would be sent to ${new URL(c.address).host}. Add a key only if you know this company.`))),
    h('div.actions', btn(changed.length ? 'Use this list' : 'Save it anyway', act(async () => { await api('aiUse'); say('The new list is in use'); location.hash = 'settings/ai'; }), 'main'), btn('Cancel', again, 'plain'))].filter(Boolean);
}

// ---- backup ----

/** Makes a fresh backup and opens Google Drive's own save screen with it. */
export async function saveToDrive() {
  const r = await device('sendBackup', { to: 'drive' });
  if (r === null) return;
  if (r === 'other') { say('Google Drive was not found, so your phone asked where to save it.'); return; }
  const yes = await ask('Did Google Drive take it?', 'If you tapped Save there, your questions and progress are safe.', [['Yes, it is saved', 'yes', 'main'], ['No', '']]);
  if (yes === 'yes') { await api('driveSaved'); say('Good. I remind you again in a week if there is something new.'); }
}

async function backup(s, again, part) {
  const [backups, state] = await Promise.all([api('backups'), device('backupState')]);
  const place = (ok, title, text) => h('div.row.check', h('span', (ok ? '✓ ' : '') + title, h('br'), h('span.small.soft', text)));
  return [back(), h('h1', 'Backup'),
    h('div.card', btn('Save to Google Drive', act(saveToDrive, again), 'main wide'), h('p.small.soft', { style: 'margin:10px 0 0' }, 'Google Drive opens with one small file. Tap Save there. It holds your questions and your progress, but no keys and no page pictures.')),
    h('h2', 'Where your data is safe'), h('div.card', place(!!s.lastDrive, 'Google Drive', s.lastDrive ? `Saved ${when(s.lastDrive)}` : 'Not saved yet'),
      place(!!s.lastBackup, 'In the app', s.lastBackup ? `By itself, ${when(s.lastBackup)}. The last 15 are kept.` : 'Made by itself after your first import'),
      onPhone && place(!!s.lastOutside, 'On the phone', s.lastOutside ? `By itself, ${when(s.lastOutside)}, in ${state?.folder ?? 'the folder Download, Job Prep'}. It stays if you uninstall the app.` : 'Follows with the next backup'),
      onPhone && place(state?.google === true, 'Google account', state?.google === false ? 'Off. Switch on phone backup in Settings, Google, Backup. Then Android keeps a hidden copy, and it can come back when you install the app again.' : 'Android keeps a hidden copy when phone backup is on (Settings, Google, Backup). It can come back when you install the app again.')),
    h('details', { open: part === 'more' }, h('summary', 'More: bring a backup back, other copies'),
      h('h3', 'Bring something back'), h('p.small.soft', { style: 'margin:4px 0 10px' }, 'From a file, or from one of the last 15 copies in the app.'), h('label.button.wide', 'Choose a backup file', filePicker('.zip,application/zip,application/octet-stream', false, async ([f]) => restore(() => base64(f).then(data => api('offer', { data })), again))), h('p.small.soft', { style: 'margin:10px 0 0' }, 'From Google Drive too: open the menu ☰ in the file window and choose Drive.'),
      backups.length > 0 && h('details', h('summary', 'Copies in the app'), backups.map(b => h('div.row', { style: 'margin-bottom:8px' }, h('span', when(b.time), h('br'), h('span.small.soft', count(b.questions, 'question'))), btn('Bring back', act(() => restore(() => api('offerOwn', { name: b.name }), again)))))),
      h('h3', { style: 'margin-top:22px' }, 'Other copies'), h('div.actions', btn('Back up now', act(async () => say(await api('backupNow') ?? 'Backup made and checked'), again)), onPhone && btn('Save somewhere else', act(async () => { if (await device('saveCopy')) say('Copy saved'); })), onPhone && btn('Change the phone folder', act(async () => { if (await device('pickFolder')) say('Folder chosen. Backups go there too.'); }, again), 'plain')))];
}

/** The two databases are separate, so either can come back alone. */
async function restore(offer, again) {
  const i = await offer(), s = await api('settings');
  let how = 'both';
  if (s.questions || s.answers) {
    const pick = (value, title, text) => h('label.tick', h('input', { type: 'radio', name: 'how', value, checked: value === how, onchange: () => { how = value; } }), h('span', h('b', title), h('br'), h('span.small.soft', text)));
    const a = await ask(`Backup from ${when(i.time)}`, h('div', h('p', count(i.questions, 'question') + (i.days ? ` and ${count(i.days, 'day')} of learning.` : ', without any learning yet.')), pick('both', 'Everything', 'Questions and progress as they were then'), pick('questions', 'Only the questions', 'Your progress stays as it is now'), pick('progress', 'Only my progress', 'Learning, streak, tests and settings; the questions stay'), pick('merge', 'Add its questions to mine', 'Nothing is replaced'), h('p.small.soft', { style: 'margin-top:12px' }, 'What is on the phone now is backed up first.')), [['Bring back', 'yes', 'main'], ['Cancel', '']]);
    if (a !== 'yes') return;
  }
  const n = await api('restore', how === 'merge' ? { merge: true } : { part: how });
  await device('refresh'); say(`Done. You have ${count(n, 'question')} now.`); await again();
}
