// Hands a question to another AI app, such as ChatGPT. This uses no key and costs nothing in this app.
import { api, device, onPhone, base64 } from './phone.js';
import { cutOut } from './prepare.js';
import { btn, act, ask, plain, LETTERS } from './ui.js';

export const APPS = { chatgpt: 'ChatGPT', claude: 'Claude', gemini: 'Gemini', other: 'Another app' };
const LINK = { chatgpt: 'https://chatgpt.com/?q=', claude: 'https://claude.ai/new?q=', gemini: 'https://gemini.google.com/app', other: 'https://chatgpt.com/?q=' };
let app = null, told = false;
export const useApp = a => { app = a || 'chatgpt'; };
export async function readyApp() { if (!app) { const s = await api('settings'); useApp(s.own['ask.app']); told = s.own['ask.told'] === '1'; } return app; }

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
