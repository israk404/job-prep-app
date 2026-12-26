// The first screen: what today asks for, drawn like an answer sheet that fills up.
import { api, device } from './phone.js';
import { h, btn, act, ask, count, dateOf, day, say, field, jobCard } from './ui.js';
import { saveToDrive } from './settings.js';
import { rowsOf } from './learn.js';
import { topicRow } from './topic.js';
import { rulesLine, todaysAims } from './rules.js';

const DAY = ['S', 'M', 'T', 'W', 'T', 'F', 'S'], MARK = { KEPT: 'kept', COMPLETE: 'full', SPARE: 'spare', PAUSE: 'paused', MISSED: 'missed', TODAY: 'now', NONE: '' };
const WORD = { KEPT: 'kept', COMPLETE: 'goal reached', SPARE: 'a spare day was used', PAUSE: 'paused', MISSED: 'missed', TODAY: 'today', NONE: 'before you began' };

export const week = t => h('div.week', t.week.map(d => h('span' + (d.mark ? '.' + (MARK[d.mark] || 'none') : ''), { role: 'img', 'aria-label': `${dateOf(d.day).toLocaleDateString('en', { weekday: 'long', timeZone: 'UTC' })}: ${WORD[d.mark]}` }, h('i', DAY[dateOf(d.day).getUTCDay()]))));

export async function today(go) {
  const [t, s, version, r] = await Promise.all([api('today'), api('settings'), device('version'), api('rules')]);
  const redo = () => go(true), top = h('div.row.top', h('h1', greeting(t)), h('div.row', btn(gear(), () => location.hash = 'settings', 'plain icon', { 'aria-label': 'Settings' })));
  const notice = t.notice && h('div.note.warn', h('p', t.notice), btn('OK', act(() => api('noticeRead'), redo)));
  if (!t.questions && !t.job.running && !t.undecided) {
    // Someone who just begins needs no news about this version.
    if (!s.own['seen.version']) await api('set', { name: 'seen.version', value: version });
    return [top, notice, t.found && back(t.found, redo), first(t)];
  }
  const learnLeft = t.left > 0, deskLeft = t.desk.target > t.desk.done, testLeft = t.test.needed && !t.test.done;
  const next = learnLeft ? [t.fresh.done + t.old.done ? 'Go on with ten questions' : 'Start with ten questions', 'learn/today'] : testLeft ? [`Take the daily test, ${t.test.size} questions`, 'daily'] : deskLeft ? [`Review ${count(t.desk.target - t.desk.done, 'question')}`, 'review'] : null;
  const g = r.on && await device('guard'), broken = g && (!(g.usage && g.overlay) ? 'a permission is missing' : g.guard?.late ? 'the phone stopped Job Prep' : g.guard?.stuck && 'no question came'), waiting = [broken && line('Your rules did not work', broken, 'rules'), ...chores(t, redo), r.on && dateOf(t.day).getUTCDay() === 5 && line('Your week', 'study and other apps', 'report')], streak = h('section.streak', t.streak ? h('div', h('p.big.num', String(t.streak)), h('p', t.streak === 1 ? 'day in a row' : 'days in a row')) : h('p', { style: 'font-weight:600;font-size:18px;max-width:130px;line-height:1.35' }, 'A new streak starts today'), h('div', week(t), h('p.small.soft', spare(t))));
  const sheet = h('section.sheet', h('div.row', h('h2', t.complete ? 'Today’s sheet is full' : 'Today’s sheet'), t.minutes > 0 && !t.complete && h('span.soft.num', `about ${t.minutes} min`)), rowsOf(t), !rowsOf(t).some(Boolean) && h('p.soft', t.desk.waiting ? 'Approve something in Review, then learning can begin.' : 'Nothing is due today.'),
    next ? btn(next[0], () => location.hash = next[1], 'main wide') : t.approved > 0 && btn('Practise more', () => location.hash = 'learn/more', 'wide'),
    !t.complete && t.work < t.least && h('p.small.soft.center', `${count(t.least - t.work, 'answer')} ${t.least - t.work === 1 ? 'keeps' : 'keep'} the day. The rest is for the goal.`));
  return [top, notice, NEW[version] && s.own['seen.version'] !== version && fresh(version, redo), news(t), t.away >= 3 && t.work < t.least && h('div.note', h('b', 'Good to see you again. '), `After ${count(t.away, 'day')} away today is a short day. Nothing has piled up: the oldest questions wait their turn.`), t.approved > 0 && s.own['start.done'] !== '1' && setup(s, redo), streak, sheet, todaysAims(r),
    (t.hasKey || t.job.running) && (t.job.running || t.job.phone || t.job.queued || t.job.looks || t.job.unchecked || t.job.unsorted) && jobCard(t.job, redo),
    h('nav', { 'aria-label': 'More ways to learn' }, t.topic && h('div.lines', { style: 'margin-bottom:14px' }, topicRow(t.topic, t.topic.topic, 'Next topic, ' + t.topic.name)),
      h('div.ways', t.lately > 0 && way('Last seven days', `${t.lately} to read`, 'week'), t.mistakes > 0 && way('Your mistakes', `${t.mistakes} to win back`, 'mistakes'), t.approved > 0 && way('Model test', t.model ? 'One is open' : 'Choose time and size', 'tests'), t.written > 0 && way('Written exam', t.writtenDue ? `${t.writtenDue} due again` : count(t.written, 'question'), 'written'), t.approved > 0 && way('Listen', 'Read aloud to you', 'listen'), t.approved > 0 && way('Rules', rulesLine(r), 'rules'))),
    waiting.some(Boolean) && [h('h2', 'Waiting for you'), h('nav.more', { 'aria-label': 'Waiting for you' }, waiting)]];
}

/** Work with the bank itself, apart from learning. */
const chores = (t, redo) => [t.desk.waiting > 0 && line('Review desk', `${t.desk.waiting} waiting`, 'review'), t.outdated > 0 && line('Answers that may be out of date', String(t.outdated), 'review/old'), t.newsDue && line('Current affairs', 'a month has passed', 'news'), t.unnamed > 0 && line('Exams without a name', String(t.unnamed), 'names'), t.job.undecided > 0 && line('Pages you may already have', String(t.job.undecided), 'add/left'), t.job.omitted > 0 && line('Questions that were left out', `on ${count(t.job.omitted, 'page')}`, 'add/left'), t.job.failed > 0 && line('Pages that could not be read', String(t.job.failed), 'add/left'), t.driveDue && line('Save your data to Google Drive', t.lastDrive ? `last on ${day(t.lastDrive)}` : 'not saved yet', null, act(saveToDrive, redo))];

const way = (label, side, to) => btn([label, h('span.small.soft.num', side)], () => location.hash = to, 'way');
const line = (label, side, to, run) => btn([h('span', label), h('span.soft.num', side)], run ?? (() => location.hash = to), 'folder');
const gear = () => { const s = h('span'); s.innerHTML = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" aria-hidden="true"><path d="M4 7h9M17 7h3M4 17h3M11 17h9M15 4.5v5M9 14.5v5"/></svg>'; return s; };

function greeting(t) {
  if (t.exam && t.exam.days >= 0) return t.exam.days === 0 ? `${t.exam.name ?? 'Exam'} is today` : `${count(t.exam.days, 'day')} to ${t.exam.name ?? 'the exam'}`;
  return 'Today';
}
const spare = t => t.pausedUntil ? 'Paused. Your streak waits.' : t.spare === 0 ? `No spare day left. ${count(t.toNextSpare, 'more day')} earn one.` : `${count(t.spare, 'spare day')} ready. A missed day uses one by itself.`;
const news = t => t.popups > 0 && !t.complete && h('p.small.soft', `Yesterday’s goal was missed, so up to ${count(t.popups, 'pop-up question')} may appear today. Finishing today’s sheet clears them.`);

/** Told once after an update, because new things are easy to miss. */
const NEW = { '0.7.4': ['Notes and written answers now help you to learn: easy words, what exams often ask with it, and a way to remember it', 'One question is enough: choose Note or Written, and the AI answers it', '“Let the AI write it better” stands under every note, word and written answer', 'Book numbers and hints like “see page 334” are no longer taken as text or answers', 'Small imports are quicker with the free Gemini key'], '0.7.3': ['See your photos and PDF pages large before you start: swipe, and tap to enlarge', 'A page with one column is no longer cut in two, so options do not get lost. If some are missing, they are looked for again', 'The AI thinks before it answers, and a better one decides when it differs from the printed answer'], '0.7.2': ['The minutes for Facebook and other apps now run by the clock. After them the questions come again, also when you closed the app in between', 'Rules shows which games are closed now, and why'], '0.7.1': ['The questions before an app now come in a second way, too, when the phone holds the first one back', 'Rules tells you when the phone has stopped Job Prep, and what to do', '“Try it now” for the questions before an app'], '0.7.0': ['Rules: a few questions before Facebook, Instagram or a game opens', 'Games after today’s sheet, and a night when your apps are closed', 'Your own milestones: one time, every day or on your days', 'A study alarm that stops after three right answers', 'Your week: time for study next to time in other apps', 'Later, when you have tested it: a strong lock that you start with your PC'], '0.6.0': ['Written exam: write on paper against the clock, then tick the points you had', 'The AI writes model answers for written questions', 'ChatGPT can mark a photo of your handwriting', 'Current affairs: copy a request for ChatGPT, paste its answer', 'Listen: the phone reads questions and answers aloud, also with the screen off'], '0.5.0': ['Every topic has its own page: notes to read, questions, and how much you know', 'Make short notes from all questions of a topic', 'Maths: “Show the steps” and “Same type, new numbers” under the answer', 'Last seven days, and one list for your mistakes', 'In a model test tap “Not sure”, and see whether guessing wins or loses marks'], '0.4.0': ['Press Start and close the app: the work goes on, and a notice tells you when it is ready', 'Add: choose exam, year and question numbers, and tell the AI what to skip', 'Notes with hidden words, and word cards, in your daily sheet', 'Share or mark text in any app and send it to Job Prep', 'Review has only two groups: Look closely, and Ready to approve'] };
const fresh = (version, redo) => h('section.note', h('h3', 'New in this version'), h('ul.news', NEW[version].map(x => h('li', x))), h('div.actions', btn('See everything', act(async () => { await api('set', { name: 'seen.version', value: version }); location.hash = 'features'; }), 'main'), btn('OK', act(() => api('set', { name: 'seen.version', value: version }), redo), 'plain')));

/** After a new installation: the copy Android kept in the person's Google account. */
const back = (f, redo) => h('section.note', h('h3', 'Welcome back'), h('p', `A copy from ${day(f.time)} came back from your Google account: ${count(f.questions, 'question')}` + (f.days ? ` and ${count(f.days, 'day')} of learning.` : '.')),
  h('div.actions', btn('Bring it back', act(async () => { await api('restore', {}); await device('refresh'); say('Everything is back'); }, redo), 'main'), btn('Start new', act(async () => { if (await ask('Start without it?', 'The copy stays in Settings, Backup.', [['Start new', 'yes'], ['Cancel', '']]) === 'yes') await api('foundNo'); }, redo), 'plain')));

/** The very first steps, in the order they are needed. */
function first(t) {
  const step = (n, title, text, label, to, ok) => h('li' + (ok ? '.ok' : ''), h('b', title), h('p.soft', ok ? 'Done' : text), !ok && btn(label, () => location.hash = to, n === 1 || t.hasKey ? 'main' : ''));
  return h('section', h('p', 'Turn your question papers and notes into a daily habit.'), h('ol.steps', step(1, 'Add your AI key', 'One free Gemini key is enough to begin.', 'Add key', 'settings/ai', t.hasKey), step(2, 'Add question papers or notes', 'Photos, PDFs or text.', 'Add', 'add', false), h('li', h('b', 'Review them'), h('p.soft', 'You approve everything before it is used.')), h('li', h('b', 'Learn a little each day'), h('p.soft', 'Five questions keep the day. The app brings each one back just before you would forget it.'))), btn('I have a backup', () => location.hash = 'settings/backup/more', 'plain quiet'));
}

export const SIZE = { light: ['Light', 'about 15 min', { new: 8, cap: 30, test: 5 }], normal: ['Normal', 'about 30 min', { new: 15, cap: 60, test: 10 }], strong: ['Strong', 'about 60 min', { new: 25, cap: 120, test: 15 }] };
export const sizeOf = g => Object.keys(SIZE).find(k => Object.entries(SIZE[k][2]).every(([n, v]) => g[n] === v));

/** Asked once, when learning can begin. */
function setup(s, redo) {
  let size = sizeOf(s.goals) ?? 'normal';
  const seg = h('div.seg'), draw = () => seg.replaceChildren(...Object.entries(SIZE).map(([k, [a, b]]) => btn([a, h('br'), h('span.small', b)], () => { size = k; draw(); }, '', { 'aria-pressed': String(size === k) }))); draw();
  const time = h('input', { type: 'time', value: s.usual });
  return h('section.note', h('h3', 'Make it your daily habit'), h('p.soft', 'You can change all of this later in Settings.'), h('p', { style: 'margin:12px 0 6px' }, 'How much each day?'), seg, field('When do you usually study? I remind you then.', time),
    h('div.actions', btn('Save', act(async () => {
      for (const [k, v] of Object.entries(SIZE[size][2])) await api('set', { name: 'goal.' + k, value: String(v) });
      await api('set', { name: 'remind.time', value: time.value });
      await api('set', { name: 'start.done', value: '1' }); await device('askNotices'); say('Saved. See you every day.');
    }, redo), 'main')));
}
