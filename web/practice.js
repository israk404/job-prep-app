// "Same type, new numbers": a few fresh questions like the one the person just had, in a window of their own. They count nowhere unless one is kept.
import { api, device } from './phone.js';
import { h, btn, act, say, inDays, LETTERS, longOptions } from './ui.js';

export async function practise(q) {
  let list = await api('similar', { id: q.id }), i = 0;
  const d = h('dialog.practice', { onclose: () => d.remove() });
  const show = () => {
    const x = list[i], began = Date.now(), last = i === list.length - 1;
    let picked = null, ms = 0;
    const options = h('div.choices' + (longOptions(x.options) ? '.long' : '')), after = h('div');
    const draw = () => options.replaceChildren(...x.options.map((o, k) => btn([h('span.dot', LETTERS[k]), h('span', o)], () => choose(k), 'choice' + (picked === null ? '' : k === x.right ? '.right' : k === picked ? '.wrong' : '.rest'), { disabled: picked !== null })));
    const keep = btn('Keep it', act(async () => {
      const k = await api('keepSimilar', { id: q.id, text: x.text, options: x.options, right: x.right, explanation: x.explanation });
      keep.remove();
      if (k.had) return say('You have this one already.');
      const r = await api('answer', { id: k.id, chosen: picked < 0 ? null : picked, feel: null, ms, mode: 'session' });
      say(`Kept in your bank. It comes back ${inDays(r.days)}.`);
    }));
    const next = last ? btn('Three more', act(async () => { next.textContent = 'Making new ones…'; try { list = await api('similar', { id: q.id }); i = 0; show(); } finally { next.textContent = 'Three more'; } }), 'main') : btn('Next', () => { i++; show(); }, 'main');
    const choose = k => {
      picked = k; ms = Date.now() - began; draw();
      const ok = k === x.right; device('tick', { good: ok });
      after.replaceChildren(...[h('p.verdict' + (ok ? '.good' : '.bad'), ok ? 'Right' : `The answer is ${LETTERS[x.right]}`), x.explanation && h('p', { style: 'white-space:pre-line' }, x.explanation), h('div.actions.even', keep, next), h('p.small.soft', { style: 'margin:10px 0 0' }, '“Keep it” puts the question into your bank, and it comes back in your learning.')].filter(Boolean));
      after.scrollIntoView({ block: 'nearest', behavior: 'smooth' });
    };
    draw(); after.append(btn('I don’t know', () => choose(-1), 'plain quiet'));
    d.replaceChildren(h('div.row', h('span.small.soft', `Same type, ${i + 1} of ${list.length}, made by AI`), btn('✕', () => d.close(), 'plain', { 'aria-label': 'Close' })), h('p.ask', x.text), options, after);
    d.scrollTo(0, 0);
  };
  document.body.append(d); show(); d.showModal();
}
