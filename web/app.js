// Joins the screens together.
import { api, device } from './phone.js';
import { h, btn, act, say, hush } from './ui.js';
import { today } from './today.js';
import { learn } from './learn.js';
import { daily, test, tests } from './test.js';
import { review, names } from './review.js';
import { add, pdf, take, preparing } from './add.js';
import { standIn } from './work.js';
import { bank, folder, question } from './bank.js';
import { progress, stubborn } from './progress.js';
import { settings } from './settings.js';
import { features } from './features.js';

const screen = document.getElementById('screen'), tabs = document.getElementById('tabs');
const ICON = { today: 'M5 4h14v16H5zM8.5 9h7M8.5 13h7M8.5 17h4', review: 'M4 12.5l5 5L20 6.5', add: 'M12 5v14M5 12h14', bank: 'M4 6h16M4 12h16M4 18h16', progress: 'M5 20V11M12 20V5M19 20v-6' };
const TABS = { today: 'Today', review: 'Review', add: 'Add', bank: 'Questions', progress: 'Progress' };
const SCREENS = { today, learn, daily, test, tests, review, add, pdf, bank, folder, q: question, progress, stubborn, settings, features, names };
const TAB = { learn: 'today', daily: 'today', test: 'today', tests: 'today', settings: 'today', features: 'today', pdf: 'add', names: 'review', folder: 'bank', q: 'bank', stubborn: 'progress' };
let badge = 0, shown = 0;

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

async function go(keep) {
  const [id, ...rest] = here(), mine = ++shown, name = SCREENS[id] ? id : 'today';
  if (!['learn', 'daily', 'test'].includes(name)) document.body.classList.remove('focus');
  const tab = TAB[name] ?? name;
  drawTabs(tab);
  try {
    const parts = await SCREENS[name](go, ...rest);
    if (mine !== shown) return;
    const y = scrollY;
    screen.replaceChildren(...[parts].flat(9).filter(Boolean));
    scrollTo(0, keep === true ? y : 0);
    count(tab);
  } catch (e) { if (mine === shown) { document.body.classList.remove('focus'); screen.replaceChildren(h('h1', 'This screen could not open'), h('p', e.message), btn('Try again', () => go(), 'main')); } }
}
async function count(tab) { const n = await api('waiting'); if (n !== badge) { badge = n; drawTabs(tab); } }
addEventListener('desk', e => { badge = e.detail; drawTabs('review'); });
addEventListener('hashchange', () => { hush(); go(); });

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
  if ((['today', 'progress'].includes(id) || id === 'settings' && !['ai', 'aiupdate'].includes(page)) && !document.querySelector('dialog[open]')) go(true);
};
/** Android's back button. Returns false when the app should close. */
window.phoneBack = () => {
  const d = [...document.querySelectorAll('dialog[open]')].pop();
  if (d) { d.close(); return true; }
  const [id] = here();
  if (id === 'today') return false;
  if (TABS[id] && !(id === 'add' && here()[1]) || ['learn', 'daily', 'test', 'tests'].includes(id) || id === 'settings' && !here()[1]) location.hash = 'today'; else if (id === 'settings') location.hash = here()[1] === 'aiupdate' ? 'settings/ai' : 'settings'; else if (id === 'pdf' || id === 'add') location.hash = 'add'; else history.back();
  return true;
};
addEventListener('unhandledrejection', e => say(e.reason?.message ?? 'Something went wrong'));
await go();
device('refresh');
standIn();
api('backupDue').then(w => w && say(w)).catch(e => say(e.message));
fromOtherApps();
