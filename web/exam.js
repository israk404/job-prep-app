// Choosing an exam: from the person's own exams, from a list of common names, or a new one.
import { api } from './phone.js';
import { h, btn, field } from './ui.js';

/** Names that often come up. Numbers of a BCS are offered while typing. */
const COMMON = ['Primary Assistant Teacher', 'NTRCA Teacher Registration', 'Combined Bank Senior Officer', 'Combined Bank Officer', 'Combined Bank Officer (Cash)', 'Bangladesh Bank Assistant Director', 'Food Department Sub-Inspector', 'Bangladesh Railway', 'Office Assistant cum Computer Typist', 'Family Planning Department', 'Rural Electrification Board (BREB)', 'Police Sub-Inspector', 'NSI Assistant Director', 'Department of Social Services', 'Land Ministry', 'Post Office', 'LGED'];
const nth = n => n + (n % 100 > 10 && n % 100 < 14 ? 'th' : ['th', 'st', 'nd', 'rd'][n % 10] ?? 'th');
const latin = s => s.replace(/[০-৯]/g, d => '০১২৩৪৫৬৭৮৯'.indexOf(d));
const same = (a, b) => a.trim().toLowerCase() === b.trim().toLowerCase();

/** What the typed words may mean, besides an exam of that very name. */
function offers(typed) {
  const m = /(\d{1,2})\s*(st|nd|rd|th|তম)?\s*(b\.?c?\.?s?\.?|বি\S*)?$/i.exec(latin(typed));
  return m && (m[3] || m[2]) && +m[1] > 0 ? [`${nth(+m[1])} BCS Preliminary`, `${nth(+m[1])} BCS Written`] : [];
}

/** Opens the list. Gives {name, year, id?}, {way: 'find'}, {way: 'none'}, or null when it was closed. */
function choose(own, extra) {
  return new Promise(done => {
    let result = null;
    const search = h('input', { placeholder: 'Search, or write a new name', 'aria-label': 'Exam name', autocapitalize: 'words', enterkeyhint: 'done' }), list = h('div.examlist');
    const d = h('dialog.choose', { tabIndex: -1, onclose: () => { d.remove(); done(result); } }, h('div.row', h('h3', 'Which exam?'), btn('✕', () => d.close(), 'plain', { 'aria-label': 'Close' })), search, list);
    const pick = r => { result = r; d.close(); };
    const row = (title, side, r) => btn([h('span.grow', title), side && h('span.small.soft.num', side)], () => pick(r), 'folder');
    const draw = () => {
      const t = search.value.trim(), has = s => latin(s).toLowerCase().includes(latin(t).toLowerCase());
      const mine = own.filter(e => has([e.name, e.year].join(' '))), meant = offers(t), names = COMMON.filter(has).filter(n => !mine.some(e => same(e.name, n) && !e.year));
      const isNew = t && ![...meant, ...names].some(n => same(n, t)) && !mine.some(e => same(e.name, t));
      list.replaceChildren(...[
        meant.map(n => row(n, '', { name: n })), isNew && row([h('b', t), h('br'), h('span.small.soft', 'Use this name')], '', { name: t }),
        !t && extra.map(([way, title, text]) => row([title, h('br'), h('span.small.soft', text)], '', { way })),
        mine.length > 0 && [h('h4', 'Your exams'), mine.slice(0, 60).map(e => row(e.name, e.year ?? '', { id: e.id, name: e.name, year: e.year }))],
        names.length > 0 && [h('h4', mine.length ? 'Other names' : 'Often used names'), names.map(n => row(n, '', { name: n }))]
      ].flat(3).filter(Boolean));
    };
    search.addEventListener('input', draw);
    search.addEventListener('keydown', e => { if (e.key === 'Enter' && search.value.trim()) { e.preventDefault(); pick({ name: search.value.trim() }); } });
    draw(); document.body.append(d); d.showModal(); d.focus();
  });
}

const FIND = ['find', 'Several exams', 'The app reads their names on the pages'], NONE = ['none', 'Not from an exam', 'A page of a book, your notes, a newspaper'];
/**
 * The field for exam and year. state: {way, exam: {id?, name, year?}}; way is null until something was chosen.
 * empty: what stands there before a choice. changed() is called after every change.
 */
export function examField(state, { empty = 'Choose the exam', find = true, none = true, changed = () => {} } = {}) {
  const box = h('div.two.exam'), now = new Date().getFullYear();
  const draw = () => {
    const one = state.way === 'one', label = one ? state.exam.name : state.way === 'none' ? NONE[1] : state.way === 'find' ? FIND[1] : empty;
    const button = h('button.select' + (state.way ? '' : '.soft'), { type: 'button', 'aria-label': `Exam: ${label}` }, h('span', label));
    button.addEventListener('click', async () => {
      const r = await choose(await api('exams'), [find && FIND, none && NONE].filter(Boolean));
      if (!r) return;
      if (r.way) { state.way = r.way; state.exam = null; } else { state.way = 'one'; state.exam = { ...r, year: r.year ?? (r.id ? null : state.exam?.year ?? null) }; }
      draw(); changed();
    });
    const years = one && h('select', { 'aria-label': 'Year', onchange: e => { state.exam = { name: state.exam.name, year: +e.target.value || null }; changed(); } }, h('option', { value: '' }, 'No year'), Array.from({ length: now + 1 - 1980 + 1 }, (_, i) => now + 1 - i).map(y => h('option', { value: String(y), selected: y === state.exam.year }, String(y))));
    box.className = one ? 'two exam' : 'exam';
    box.replaceChildren(...[field('Exam', button), years && field('Year', years)].filter(Boolean));
  };
  draw();
  return box;
}
export const examText = e => [e.name, e.year].filter(Boolean).join(', ');
