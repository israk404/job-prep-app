// Current affairs. ChatGPT searches the web, the person pastes its answer, and every fact waits in Review with a link to its source.
import { api, device, onPhone } from './phone.js';
import { h, btn, act, say, count, filePicker } from './ui.js';
import { APPS, handOver, readyApp } from './askai.js';

let months = 0, many = 25;
export async function news(go) {
  const [s, app] = await Promise.all([api('news'), readyApp()]), name = APPS[app] && app !== 'other' ? APPS[app] : 'another AI', result = h('div', { 'aria-live': 'polite' });
  const text = h('textarea', { rows: 4, placeholder: 'The whole answer, from { to }', autocapitalize: 'off', spellcheck: 'false', 'aria-label': 'The answer' });
  const seg = (list, now, pick) => { const d = h('div.seg'); const draw = v => d.replaceChildren(...list.map(([k, t]) => btn(t, () => { pick(k); draw(k); }, '', { 'aria-pressed': String(k === v) }))); draw(now); return d; };
  const request = () => api('newsAsk', { ...(months ? { months } : {}), count: many });
  const take = act(async () => {
    if (!text.value.trim()) throw new Error(`Paste the answer of ${name} first.`);
    const r = await api('newsTake', { text: text.value }); text.value = '';
    dispatchEvent(new CustomEvent('desk', { detail: r.waiting }));
    result.replaceChildren(h('div.note', h('h3', r.added ? count(r.added, 'new question') : 'Nothing new'), h('p', [r.added && `${r.added === 1 ? 'It waits' : 'They wait'} in Review, each with a button that opens its source.`, r.had && `${r.had} you had already.`, r.bad && `${r.bad} could not be used, because the answer or the source was missing.`].filter(Boolean).join(' ')), r.added > 0 && btn('Review them', () => location.hash = 'review/look', 'main')));
    result.scrollIntoView({ block: 'nearest', behavior: 'smooth' });
  });
  text.addEventListener('paste', () => setTimeout(take));
  const paste = act(async () => { const t = onPhone ? await device('paste') : await navigator.clipboard.readText(); if (!t?.trim()) throw new Error('Nothing is copied yet. Copy the whole answer first.'); text.value = t; await take(); });
  const last = s.until ? 'Since ' + new Date(s.since).toLocaleDateString('en-GB', { day: 'numeric', month: 'short' }) : 'Last month';
  return [btn('‹ Back', () => history.back(), 'plain back'), h('h1', 'Current affairs'), h('p.soft', `The AIs in this app do not know the newest news. ${name === 'another AI' ? 'Another AI' : name} can search the web, so it collects the facts for you. No key is needed.` + (s.all ? ` You have ${count(s.all, 'question')} so far.` : '')),
    h('h2', 'From when?'), seg([[0, last], [3, '3 months'], [6, '6 months']], months, v => { months = v; }), h('h2', 'How many questions?'), seg([[15, '15'], [25, '25'], [40, '40']], many, v => { many = v; }),
    h('ol.steps', h('li', h('b', `Give ${name} the request`), h('p.soft', 'Web search has to be on there. The answer may take a minute or two.'), h('div.actions', btn(name === 'another AI' ? 'Copy it and open the AI' : `Copy it and open ${name}`, act(async () => { await handOver(app, await request()); say('Copied. If the box is empty, hold it and paste.'); }), 'main'))),
      h('li', h('b', 'Copy its whole answer and come back'), h('p.soft', 'It is one block that begins with { and ends with }.'), h('div.actions', btn('Paste the answer', paste, 'main')), h('details', h('summary', 'Paste it yourself, or choose a file'), text, h('div.actions', btn('Read it', take), h('label.button', 'Choose a file', filePicker('.json,application/json,text/plain', false, async ([f]) => { text.value = await f.text(); await take(); }))))),
      h('li', h('b', 'Look at each one in Review'), h('p.soft', 'An AI can be wrong about news. Tap “Open the source” when you are not sure.'), result)),
    s.waiting > 0 && h('div.lines', btn([h('span', 'News in Review'), h('span.soft.num', String(s.waiting))], () => location.hash = 'review/look', 'folder'))];
}
