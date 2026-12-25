// Listening: the phone reads a question, waits, and says the answer. Android does the reading, so it goes on with the screen off.
import { api, device, onPhone } from './phone.js';
import { h, btn, act, count } from './ui.js';

const TITLE = { today: 'What is due today', week: 'Last seven days', mistakes: 'Your mistakes', note: 'Notes', word: 'Words', written: 'Short written questions' };
const to = (kind, a, b) => ['listen', kind, a, b].filter(x => x != null).map(encodeURIComponent).join('/');
/** Stands beside the button that starts a round. */
export const listenButton = (kind, a, b) => btn([icon('play'), 'Listen'], () => location.hash = to(kind, a, b));
const RATE = [['0.8', 'Slow'], ['1', 'Normal'], ['1.25', 'Fast']], GAP = [['2000', '2 s'], ['4000', '4 s'], ['7000', '7 s']];
const ICON = { play: 'M8 5v14l11-7z', pause: 'M7 5h3.5v14H7zM13.5 5H17v14h-3.5z', prev: 'M18 5v14L8.5 12zM5 5h2.5v14H5z', next: 'M6 5l9.5 7L6 19zM16.5 5H19v14h-2.5z' };
const icon = name => { const s = h('span.sign'); s.innerHTML = `<svg viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><path d="${ICON[name]}"/></svg>`; return s; };
const back = () => btn('‹ Back', () => history.back(), 'plain back');

/** #listen: what is there to hear? */
async function choose() {
  const [n, now] = await Promise.all([api('hear'), device('listenState')]), line = (label, x, where) => btn([h('span', label), h('span.soft.num', String(x))], () => location.hash = where, 'folder');
  const rows = [n.topic && line(`Next topic, ${n.topic.topic}`, n.topic.count, to('topic', n.topic.subject, n.topic.topic)), ...Object.entries(TITLE).map(([k, t]) => n[k] > 0 && line(t, n[k], to(k)))].filter(Boolean);
  return [back(), h('h1', 'Listen'), h('p.soft', 'The phone reads a question, waits, and says the answer. Good for the bus, a walk or the kitchen.'),
    now && h('div.note', h('p', h('b', now.playing ? 'Playing: ' : 'Paused: '), `${now.title}, ${now.at + 1} of ${now.of}`), btn('Open it', () => location.hash = now.from, 'main')),
    rows.length ? h('div.lines', rows) : h('p', 'There is nothing to read aloud yet. Calculations, spelling and drawings are left out.')];
}

/** #listen/week, #listen/topic/bangla/সন্ধি and so on. */
export async function listen(go, kind, a, b) {
  if (!kind) return choose();
  const here = location.hash.slice(1), title = kind === 'topic' ? b || 'Without a topic' : TITLE[kind] ?? 'Listen';
  const [items, s, now] = await Promise.all([api('listen', { kind, ...(kind === 'topic' ? { subject: a, topic: b ?? '' } : {}) }), api('settings'), device('listenState')]);
  if (!items.length) return [back(), h('h1', title), h('p', 'There is nothing to read aloud here yet. Calculations, spelling and drawings are left out.')];
  let rate = s.own['listen.rate'] ?? '1', gap = s.own['listen.gap'] ?? '4000', state = now?.from === here ? now : null, began = !!state;
  const words = h('div'), card = h('article.heard', words), place = h('p.small.soft.num.center'), fill = h('i'), play = btn('', null, 'main play'), hint = h('div');
  const change = async () => { await api('set', { name: 'listen.rate', value: rate }); await api('set', { name: 'listen.gap', value: gap }); if (state) await device('listenDo', { do: 'change', rate: +rate, gap: +gap }); };
  const seg = (list, get, set) => { const d = h('div.seg'); const draw = () => d.replaceChildren(...list.map(([v, t]) => btn(t, act(async () => { set(v); draw(); await change(); }), '', { 'aria-pressed': String(get() === v) }))); draw(); return d; };
  const step = what => btn(icon(what), act(async () => { if (!state) return; await device('listenDo', { do: what }); await look(); }), 'step', { 'aria-label': what === 'prev' ? 'The one before' : 'The next one' }), prev = step('prev'), next = step('next');
  let drawn = '';
  const draw = () => {
    const over = began && !state, x = state ?? { ...items[over ? items.length - 1 : 0], at: 0, of: items.length }, on = !!state?.playing, now = JSON.stringify([over, x.at, x.answered, on, state?.problem]);
    if (now === drawn) return;
    drawn = now;
    words.replaceChildren(h('p.ask', x.show), h('p.reply' + (x.answered || over ? '' : '.wait'), x.answer)); card.scrollTo(0, 0);
    place.textContent = over ? 'Finished' : `${x.at + 1} of ${x.of}`; fill.style.width = `${over ? 100 : 100 * x.at / x.of}%`;
    play.replaceChildren(icon(on ? 'pause' : 'play'), h('span', on ? 'Pause' : over ? 'Again' : state ? 'Go on' : 'Start')); prev.disabled = next.disabled = !state;
    hint.replaceChildren(...(state?.problem ? [h('div.note.warn', h('p', h('b', 'Your phone cannot read this aloud yet. '), 'Open the voice settings, choose Google’s speech service and download the voice “Bangla (Bangladesh)”. Then come back and tap “Go on”.'), btn('Open the voice settings', act(() => device('voices')), 'main'))] : []));
  };
  const look = async () => { const x = await device('listenState'); state = x?.from === here ? x : null; draw(); };
  play.addEventListener('click', act(async () => {
    if (!onPhone) throw new Error('Listening works only on the phone.');
    if (state) await device('listenDo', { do: state.playing ? 'pause' : 'play' }); else { await device('listen', { title, from: here, items, at: 0, rate: +rate, gap: +gap }); began = true; }
    await new Promise(r => setTimeout(r, 250)); await look();
  }));
  draw();
  const timer = setInterval(() => { if (card.isConnected) card.dataset.on = 1; else if (card.dataset.on) return clearInterval(timer); if (began && !document.hidden) look().catch(() => {}); }, 600);
  return [back(), h('h1', title), h('p.soft', `${count(items.length, 'question')} to hear. Say the answer to yourself before the phone does.`), card, h('div.meter', fill), place, h('div.player', prev, play, next), hint,
    h('h2', 'How fast?'), seg(RATE, () => rate, v => { rate = v; }), h('h2', 'Time to think'), seg(GAP, () => gap, v => { gap = v; }), h('p.small.soft', 'You can switch the screen off or open another app. The buttons are also in the notice.')];
}
