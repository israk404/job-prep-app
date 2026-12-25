// The quiet row under an answered question: ask another AI, explain, check, edit.
import { api } from './phone.js';
import { h, btn, act, say, pageView, sourceButton, LETTERS, maker, list } from './ui.js';
import { askButton } from './askai.js';
import { editor } from './review.js';
import { practise } from './practice.js';

/** Keeps the fact of a question as a note. An AI writes it in the background, and it waits in Review. */
const keepNote = q => { const b = btn('Save as note', act(async () => { const r = await api('noteFrom', { id: q.id }); if (r.had) return say('You saved this as a note before.'); await api('start'); b.remove(); say('Saved. The note will wait in Review.'); })); return b; };

/** The same row under a note, a word or a written question. */
export const cardHelp = (q, changed) => [h('div.help', { role: 'group', 'aria-label': 'Help with this' }, askButton(q), q.page && q.images > 0 && btn('See the page', () => pageView(q)), btn('Edit', act(async () => { if (await editor(q.id)) await changed?.(); })))];

/** q is a question as it was shown, with its options in the order of that time. changed(q) is called after it was edited or removed. */
export function helpRow(q, changed) {
  const out = h('div'), letter = o => o == null ? 'no option' : LETTERS[q.order.indexOf(o)] ?? '?';
  const wait = (b, label, work) => { b.textContent = label; const was = b.dataset.name; return work().finally(() => { b.textContent = was; }); };
  const named = (name, run) => { const b = btn(name, act(e => run(b, e))); b.dataset.name = name; return b; };
  const edit = act(async () => { if (await editor(q.id)) await changed?.(); });

  // A calculation needs its steps, and more of the same kind to practise.
  const explain = named(q.sum ? 'Show the steps' : 'Explain simply', b => wait(b, 'Asking…', async () => { q.more = await api('more', { id: q.id }); more(); b.remove(); }));
  const same = q.sum && named('Same type, new numbers', b => wait(b, 'Making new ones…', () => practise(q)));
  const more = () => out.prepend(h('p.morebox', q.more));
  const check = named('Check answer', b => wait(b, 'Checking…', async () => {
    const r = await api('verify', { id: q.id }), who = r.votes.map(v => maker(v.model)), one = r.votes.every(v => v.option === r.votes[0].option);
    const says = one ? `${who.length > 2 ? `All ${who.length} AIs say` : who.length > 1 ? `${list(who)} both say` : `${who[0]} says`} ${letter(r.votes[0].option)}` : list(r.votes.map(v => `${maker(v.model)} says ${letter(v.option)}`));
    b.remove();
    out.append(h('div.morebox' + (r.same ? '' : '.doubt'),
      h('p', h('b', r.same ? 'The answer is confirmed. ' : 'The AIs do not confirm this answer. '), says + '.', r.same ? '' : ' It is back in Review and rests here until you decide.'),
      r.votes.some(v => v.reason) && h('details', h('summary', 'Their reasons'), r.votes.filter(v => v.reason).map(v => h('p', h('b', maker(v.model) + ': '), v.reason))),
      !r.same && btn('Decide now', edit)));
    if (!r.same) dispatchEvent(new CustomEvent('desk', { detail: r.left }));
  }));
  if (q.more) more();
  // What came from the web is newer than anything the AIs of this app know, so its source is the better proof.
  return [out, h('div.help', { role: 'group', 'aria-label': 'Help with this question' }, askButton(q), q.link ? sourceButton(q) : [!q.more && explain, same, check], !q.sum && keepNote(q), btn('Edit', edit))];
}
