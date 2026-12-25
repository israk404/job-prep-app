// Hands a question to another AI app, such as ChatGPT. This uses no key and costs nothing in this app.
import { api, device, onPhone, base64 } from './phone.js';
import { cutOut } from './prepare.js';
import { btn, act, ask, plain, LETTERS } from './ui.js';

export const APPS = { chatgpt: 'ChatGPT', claude: 'Claude', gemini: 'Gemini', other: 'Another app' };
const LINK = { chatgpt: 'https://chatgpt.com/?q=', claude: 'https://claude.ai/new?q=', gemini: 'https://gemini.google.com/app', other: 'https://chatgpt.com/?q=' };
let app = null, told = false, marked = false;
export const useApp = a => { app = a || 'chatgpt'; };
export async function readyApp() { if (!app) { const s = await api('settings'); useApp(s.own['ask.app']); told = s.own['ask.told'] === '1'; marked = s.own['mark.told'] === '1'; } return app; }

/** The answer this app has stored is left out on purpose, so the other AI works it out by itself. */
const words = q => `This is a multiple-choice question from a Bangladesh government job exam.${q.picture ? ' Its drawing is in the picture.' : ''} Work out the right answer yourself.

${q.text}
${q.options.map((o, i) => `${LETTERS[i]}) ${o}`).join('\n')}

Tell me which option is right and why, why the others are wrong, and an easy way to remember it. If no option is right or you are not sure, say so. If the answer can change with time, look up the newest facts on the web. Answer in the language of the question, in simple words.`;

/** For notes, words and written questions there is nothing to solve, so the other AI explains and adds what helps to remember. */
const about = q => `I am learning this for job exams in Bangladesh:

${q.text}
${q.options.filter(Boolean).map(l => '- ' + plain(l)).join('\n')}${q.explanation ? '\n' + q.explanation : ''}

Check whether it is right. If something in it can change with time, look up the newest facts on the web. Then explain it in simple words, give me an easy way to remember it, and tell me what an exam could ask about it. Answer in the language of the text.`;

/** A whole topic explained by the other AI, with the person's own weak points. */
const lesson = t => `I prepare for government job exams in Bangladesh, such as BCS, bank and primary school. Teach me the topic “${t.topic}” of the subject “${t.name}”, in simple words, as a good teacher would.

1. What exams ask most often about it.
2. The ${t.subject === 'math' ? 'rules and formulas with one short worked example each, and the quickest way in the exam hall' : t.makes === 'word' ? 'words and phrases that are asked most, each with its meaning and one example' : ['bangla', 'english'].includes(t.subject) ? 'rules with short examples, and the exceptions' : 'facts in short lines, with names, years and numbers. Look up the newest ones on the web where they can change'}.
3. What is easily confused, and an easy way to remember it.
4. Five typical MCQs with their answers at the end.${t.missed.length ? `\n\nI got these wrong, so explain them well:\n${t.missed.map(x => '- ' + x).join('\n')}` : ''}

Answer in Bangla${t.subject === 'english' ? ', with the examples in English' : ''}.`;

/** The person's handwriting goes to the other AI as a photo that is taken there. */
const marking = q => `I answered this question of a written exam for a government job in Bangladesh by hand. I send you a photo of my answer${q.form === 'long' ? ', maybe of several pages' : ''}. If there is no photo yet, ask me for it.

The question (${q.marks} marks):
${q.text}
${q.options.filter(Boolean).length ? `\nWhat a full answer should have:\n${q.options.filter(Boolean).map(x => '- ' + x).join('\n')}\n` : ''}${q.explanation ? `\nA model answer, only to compare. Mine may be right in other words:\n${q.explanation}\n` : ''}
Read my handwriting and mark it as a strict examiner would:
1. The marks out of ${q.marks}, and why.
2. What is good, and what is missing or wrong.
3. Every mistake in spelling, grammar or calculation, with its correction.
4. How to win more marks next time, with two or three of my sentences written better.
If you cannot read a word, ask me and do not guess. Answer in Bangla${/[a-z]{4}/i.test(q.text) && !/[\u0980-\u09ff]/.test(q.text) ? ', and correct my English in English' : ''}.`;

export function markButton(q) {
  const name = app === 'other' ? 'another AI' : APPS[app] ?? 'ChatGPT';
  return btn(`Let ${name} mark it`, act(async () => {
    if (!marked) {
      const go = await ask(`${name.replace(/^./, c => c.toUpperCase())} marks your handwriting`, 'It opens with the question and the points. There, take a photo of your answer and send both together. The text is also copied: if the box is empty, hold it and paste.', [['Open', 'yes', 'main'], ['Cancel', '']]);
      if (go !== 'yes') return;
      marked = true; await api('set', { name: 'mark.told', value: '1' });
    }
    await handOver(app, marking(q));
  }));
}

export const lessonButton = t => btn(app === 'other' ? 'Let another AI teach me this topic' : `Let ${APPS[app] ?? 'ChatGPT'} teach me this topic`, act(() => handOver(app, lesson(t))));

/** Opens the chosen app with some text. The text is copied as well, in case the app does not take it over. */
export async function handOver(which, text, image) {
  if (onPhone) return device('askAi', { app: which, text, image });
  try { await navigator.clipboard.writeText(text); } catch { /* the link holds the text too */ }
  window.open(which === 'gemini' ? LINK.gemini : LINK[which] + encodeURIComponent(text), '_blank');
}

export function askButton(q) {
  const name = app === 'other' ? 'Ask another AI' : `Ask ${APPS[app] ?? 'ChatGPT'}`;
  return btn(name, act(async () => {
    if (!told) {
      const go = await ask(`${APPS[app] ?? 'ChatGPT'} opens with this`, 'For a question it does not see the answer you have here, so you can compare the two. The text is also copied: if the box is empty, hold it and paste.', [['Open', 'yes', 'main'], ['Cancel', '']]);
      if (go !== 'yes') return;
      told = true; await api('set', { name: 'ask.told', value: '1' });
    }
    const image = q.picture && q.page && q.images ? await cutOut({ ...q, source: null }).then(base64).catch(() => null) : null;
    await handOver(app, (q.kind ?? 'mcq') === 'mcq' ? words(q) : about(q), image);
  }));
}
