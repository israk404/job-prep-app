// Adding photos and PDFs: the phone prepares the pages, then the person chooses what the AI may read.
import { api, device } from './phone.js';
import { prepare, sha256 } from './prepare.js';
import { h, btn, act, ask, say, count, money, day, filePicker, jobCard } from './ui.js';

let goTo = () => {};
let getting = null;      // progress while pages are being prepared
let problems = [];
export async function add(go) {
  goTo = go;
  const s = await api('home'), plan = getting ? null : await api('plan');
  if (getting) return [h('h1', 'Getting pages ready'), getting.box];
  const pick = h('label.pick', 'Choose photos or PDFs', h('span', 'Any layout: book pages, screenshots, scanned papers'), filePicker('image/*,application/pdf', true, take));
  const trouble = problems.length > 0 && h('div.card', h('h3', 'Some files had problems'), problems.map(p => h('p.small', p)));
  if (!plan.pages.length) return [h('h1', 'Add questions'), pick, h('label.button.wide', 'Take a photo', h('input', { type: 'file', accept: 'image/*', capture: 'environment', onchange: async e => { const f = [...e.target.files]; e.target.value = ''; if (f.length) await act(() => take(f))(); } })), trouble,
    (s.job.stage || s.queued || s.unchecked > 0) && [h('h2', 'In progress'), jobCard(s.job, () => location.hash = 'review')],
    h('h2', 'How it works'), h('p', 'Your phone first cuts and reads the pages by itself, without AI. If you already have a page, it tells you before anything is spent. After the AI has read them, every question waits in Review for your approval.')];
  return [h('h1', 'Choose what to read'), trouble, planView(plan), h('h2', 'Add more'), pick];
}

export async function take(files) {
  const list = [], known = [];
  for (const file of files) {
    const sha = await sha256(await file.arrayBuffer()), had = list.some(x => x.sha === sha) ? 'twice' : await api('known', { sha });
    if (had === 'twice') continue;
    (had ? known : list).push({ file, sha, had });
  }
  if (known.length) {
    const lines = known.slice(0, 4).map(k => `${k.file.name}: ${count(k.had.questions, 'question')}, added ${day(k.had.time)}`).join('\n') + (known.length > 4 ? `\nand ${known.length - 4} more` : '');
    const a = await ask(known.length === 1 ? 'You already added this file' : `You already added ${known.length} of these files`, h('span', { style: 'white-space:pre-line' }, lines), [['Leave out', 'no', 'main'], ['Add again anyway', 'yes']]);
    if (a === 'yes') list.push(...known); else if (a === null) return;
  }
  if (!list.length) return;
  const note = h('p.soft.num', 'Opening…'), fill = h('i', { style: 'width:0' }), started = Date.now();
  getting = { stop: false, box: h('div.card', h('p', 'Your phone is reading the pages itself. No AI is used yet.'), h('div.meter', fill), note, h('button', { type: 'button', onclick: () => { getting.stop = true; note.textContent = 'Stopping after this page…'; } }, 'Stop')) };
  await goTo();
  await device('awake', { on: true });
  try {
    problems = await prepare(list, ({ done, total }) => {
      fill.style.width = 100 * done / total + '%';
      const left = done ? (Date.now() - started) / done * (total - done) / 60000 : 0;
      note.textContent = `${done} of ${total} pages` + (done > 1 && done < total ? left < 1 ? ', under a minute left' : `, about ${Math.ceil(left)} min left` : '');
    }, () => getting.stop);
  } finally { getting = null; await device('awake', { on: false }); }
  if (location.hash === '#add') await goTo(); else say('Your pages are ready. Open Add to continue.');
}

function planView(plan) {
  const groups = [['Already in your bank', p => p.match?.same, false], ['Maybe already in your bank', p => p.match && !p.match.same, false], ['New pages', p => !p.match && !p.empty, true], ['Pages with almost no text', p => !p.match && p.empty, false]];
  const boxes = new Map(), total = h('p.num'), start = btn('', null, 'main.wide');
  const name = p => p.file + (p.mode === 'text' || p.no > 1 || plan.pages.some(o => o !== p && o.file === p.file && o.no > 1) ? `, page ${p.no}` : p.part || plan.pages.some(o => o !== p && o.file === p.file && o.no === p.no) ? (p.part ? ', right page' : ', left page') : '');
  const chosen = () => plan.pages.filter(p => boxes.get(p.id).checked);
  const update = () => {
    const c = chosen(), cost = c.reduce((a, p) => a + p.cost, 0), n = c.reduce((a, p) => a + p.questions, 0);
    total.textContent = c.length ? `About ${count(n, 'question')}, ` + (cost === 0 ? 'free with your Gemini key.' : cost < .01 ? 'less than $0.01.' : `about ${money(cost)}.`) : 'Nothing is chosen.';
    start.textContent = c.length ? `Read ${count(c.length, 'page')} with AI` : 'Leave all pages out';
  };
  start.addEventListener('click', act(async () => {
    const c = chosen();
    if (c.length && !plan.hasKey) { location.hash = 'settings'; throw new Error('Add an AI key first. Your pages are kept.'); }
    await api('decide', { read: c.map(p => p.id), skip: plan.pages.filter(p => !c.includes(p)).map(p => p.id) });
    problems = [];
    if (c.length) { await api('start'); location.hash = 'review'; } else await goTo();
  }));
  const view = [
    plan.exams.map(e => h('div.card', h('h3', `You may already have this exam`), h('p', `${e.file} looks like ${e.exam}. You have ${count(e.questions, 'question')} from it.`), h('p.soft', 'Reading it again adds only new questions and missing answers.'))),
    groups.map(([title, test, on]) => {
      const mine = plan.pages.filter(test);
      if (!mine.length) return null;
      const rows = mine.map(p => {
        const c = h('input', { type: 'checkbox', checked: on, onchange: update }); boxes.set(p.id, c);
        const m = p.match;
        return h('label.sheetline', p.images ? h('img', { src: `pictures/p${p.id}_0.jpg`, alt: '', loading: 'lazy' }) : h('span.noimg'),
          h('span.grow', h('span', name(p)), h('br'), h('span.small.soft', m ? m.twin ? 'The same page is in this list already' : (m.known ? `${m.known} of about ${Math.max(m.known, p.questions)} questions found in your bank` : m.same ? 'Same page' : 'Looks like a page you have') + (m.where ? `, ${m.where}` : '') : `About ${count(p.questions, 'question')}`)), c);
      });
      const all = h('button.plain.small', { type: 'button', onclick: () => { const v = !mine.every(p => boxes.get(p.id).checked); mine.forEach(p => { boxes.get(p.id).checked = v; }); update(); } }, 'All / none');
      return [h('div.row', h('h2', `${title} (${mine.length})`), mine.length > 1 && all), !on && h('p.small.soft', mine[0].match ? 'Not chosen, so no AI is spent on them. Tick one to read it again: only new questions and missing answers are added.' : 'Not chosen, so no AI is spent on them.'), h('div.card', rows)];
    }),
    h('div.foot', total, start)
  ];
  update();
  return view;
}

export const preparing = () => !!getting;
