// The phone's own part of the work, one page after the other. On a phone it runs in a web page that nobody sees,
// kept alive by Android while the app is closed. The open app only steps in when that page does not answer.
import { api, onPhone } from './phone.js';
import { prepareOne, rest, closePaper } from './prepare.js';

const BACK = location.pathname.endsWith('work.html'), me = (BACK ? 'back-' : 'open-') + Math.random().toString(36).slice(2), pause = ms => new Promise(ok => setTimeout(ok, ms));
let on = false;

export async function work() {
  if (on) return;
  on = true;
  let did = false;
  const beat = setInterval(() => api('todoBeat', { who: me }).catch(() => {}), 8000);
  try {
    for (;;) {
      const t = await api('todoNext', { who: me });
      if (!t) break;
      if (t.busy) { await pause(4000); continue; }
      did = true;
      try { await prepareOne(t); await api('todoDone', { id: t.id }); } catch (e) { closePaper(); await api('todoFail', { id: t.id, why: e.message }); }
    }
  } finally { clearInterval(beat); closePaper(); if (did) await rest(); on = false; }
}

/** For the open app: looks now and then whether pages wait and nobody works on them. */
export function standIn() {
  let alone = 0;
  const look = async () => {
    const w = on || document.hidden ? null : await api('helper').catch(() => null);
    alone = w?.left > 0 && !w.alive ? alone + 1 : 0;
    // On a phone the hidden page gets some time to begin.
    if (alone > (onPhone ? 3 : 0)) { alone = 0; work().catch(() => {}); }
    setTimeout(look, onPhone ? 5000 : 1000);
  };
  look();
}
