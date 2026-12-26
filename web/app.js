// Joins the screens together.
import { api, device } from './phone.js';
import { h, btn, act, say, hush, leaveTo } from './ui.js';
import { today } from './today.js';
import { learn, homeOf } from './learn.js';
import { daily, test, tests } from './test.js';
import { review, names } from './review.js';
import { add, pdf, take, preparing } from './add.js';
import { standIn } from './work.js';
import { bank, folder, question } from './bank.js';
import { subject, topic, week, mistakes } from './topic.js';
import { written, write, paper } from './write.js';
import { news } from './news.js';
import { listen } from './listen.js';
import { progress } from './progress.js';
import { settings } from './settings.js';
import { rules, report } from './rules.js';
import { features } from './features.js';

const screen = document.getElementById('screen'), tabs = document.getElementById('tabs');
const ICON = { today: 'M5 4h14v16H5zM8.5 9h7M8.5 13h7M8.5 17h4', review: 'M4 12.5l5 5L20 6.5', add: 'M12 5v14M5 12h14', bank: 'M4 6h16M4 12h16M4 18h16', progress: 'M5 20V11M12 20V5M19 20v-6' };
const TABS = { today: 'Today', review: 'Review', add: 'Add', bank: 'Questions', progress: 'Progress' };
const SCREENS = { today, learn, daily, test, tests, review, add, pdf, bank, folder, subject, topic, week, mistakes, written, write, paper, news, listen, q: question, progress, settings, rules, report, features, names };
const TAB = { learn: 'today', daily: 'today', test: 'today', tests: 'today', settings: 'today', features: 'today', pdf: 'add', names: 'review', folder: 'bank', subject: 'bank', topic: 'bank', q: 'bank', week: 'today', mistakes: 'today', written: 'today', write: 'today', paper: 'today', listen: 'today', news: 'add', rules: 'today', report: 'today' };
let badge = 0, shown = 0, tab = 'today';

function drawTabs(now) {
  tabs.replaceChildren(...Object.entries(TABS).map(([id, label]) => {
    const a = h('a', { href: '#' + id, 'aria-current': id === now ? 'page' : null });
    a.innerHTML = `<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="${ICON[id]}"/></svg>`;
    a.append(label); if (id === 'review' && badge) a.append(h('b', { 'aria-label': badge + ' waiting' }, badge > 999 ? '999+' : String(badge)));
    a.addEventListener('click', e => { if (location.hash === '#' + id) { e.preventDefault(); go(); } });
    return a;
  }));
}
const here = () => (location.hash.slice(1) || 'today').split('/').map(decodeURIComponent);

/** keep: true stays at the same place of the page, a number goes to that place. */
async function go(keep) {
  const [id, ...rest] = here(), mine = ++shown, name = SCREENS[id] ? id : 'today';
  if (!['learn', 'daily', 'test', 'write', 'paper'].includes(name)) document.body.classList.remove('focus');
  tab = TAB[name] ?? name;
  drawTabs(tab);
  try {
    const parts = await SCREENS[name](go, ...rest);
    if (mine !== shown) return;
    const y = scrollY;
    screen.replaceChildren(...[parts].flat(9).filter(Boolean));
    scrollTo(0, keep === true ? y : +keep || 0);
    count();
  } catch (e) { if (mine === shown) { document.body.classList.remove('focus'); screen.replaceChildren(h('h1', 'This screen could not open'), h('p', e.message), btn('Try again', () => go(), 'main')); } }
}
async function count() { const n = await api('waiting'); if (n !== badge) { badge = n; drawTabs(tab); } }
addEventListener('desk', e => { badge = e.detail; drawTabs(tab); });
// Going back shows a page where it was left, new pages begin at the top.
const left = new Map();
let returns = false;
window.navigation?.addEventListener('navigate', e => { returns = e.navigationType === 'traverse'; });
addEventListener('hashchange', e => { hush(); if (e.oldURL) left.set(new URL(e.oldURL).hash, scrollY); go(returns ? left.get(location.hash) : 0); returns = false; });

async function fromOtherApps() {
  const names = await device('inbox');
  if (!names?.length || preparing()) return;
  const files = await Promise.all(names.map(async n => { const b = await (await fetch('inbox/' + encodeURIComponent(n))).blob(); return new File([b], n, { type: b.type }); }));
  await device('inboxClear');
  location.hash = 'add';
  await act(() => take(files))();
}
window.phoneShared = () => fromOtherApps();
/** Opened from a reminder or the widget. */
window.phoneOpen = to => { if (location.hash === '#' + to) go(); else location.hash = to; };
/** Back in front after a while: the day may have changed. */
window.phoneBackAgain = () => {
  const [id, page] = here();
  // Not where something may be half done, such as pasting a key or Claude's answer.
  if ((['today', 'progress', 'report'].includes(id) || id === 'rules' && (!page || page === 'lock') || id === 'settings' && !['ai', 'aiupdate'].includes(page)) && !document.querySelector('dialog[open]')) go(true);
};
/** Android's back button. Returns false when the app should close. */
window.phoneBack = () => {
  const d = [...document.querySelectorAll('dialog[open]')].pop();
  if (d) { d.close(); return true; }
  const [id, ...rest] = here();
  if (id === 'today') return false;
  if (id === 'learn') { leaveTo(homeOf(...rest)); return true; }
  if (id === 'rules' || id === 'report') { location.hash = rest.length || id === 'report' ? 'rules' : 'today'; return true; }
  if (id === 'write' || id === 'paper' || ['daily', 'test'].includes(id) && document.querySelector('.testtop')) { const cross = document.querySelector('.roundtop button, .testtop button'); cross ? cross.click() : leaveTo('written'); return true; }
  if (TABS[id] && !(id === 'add' && here()[1]) || ['daily', 'test', 'tests', 'week', 'mistakes', 'written'].includes(id) || id === 'settings' && !here()[1]) location.hash = 'today'; else if (id === 'settings') location.hash = here()[1] === 'aiupdate' ? 'settings/ai' : 'settings'; else if (id === 'pdf' || id === 'add') location.hash = 'add'; else history.back();
  return true;
};
addEventListener('reached', e => setTimeout(() => say(`Milestone reached: ${e.detail.join(', ')}`), 700));
addEventListener('unhandledrejection', e => say(e.reason?.message ?? 'Something went wrong'));
await go();
device('refresh');
standIn();
api('backupDue').then(w => w && say(w)).catch(e => say(e.message));
fromOtherApps();
