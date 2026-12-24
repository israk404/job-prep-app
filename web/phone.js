// Talks to the app's own code: on the phone through Android, on a computer through the test server.
const waiting = new Map();
let next = 1;
window.phoneAnswer = (id, answer) => { const w = waiting.get(id); waiting.delete(id); w?.(answer); };

const open = async reply => {
  const r = typeof reply === 'string' ? JSON.parse(reply) : reply;
  if (r.error) throw new Error(r.error);
  return r.ok;
};

export const onPhone = !!window.Phone;

export async function api(name, args = {}) {
  if (!onPhone) return open(await (await fetch('api/' + name, { method: 'POST', body: JSON.stringify(args) })).json());
  return open(await new Promise(done => { const id = next++; waiting.set(id, done); window.Phone.call(id, name, JSON.stringify(args)); }));
}

/** Things only Android can do, such as choosing a folder. Returns null on a computer. */
export async function device(name, args = {}) {
  if (!onPhone) return null;
  return open(await new Promise(done => { const id = next++; waiting.set(id, done); window.Phone.device(id, name, JSON.stringify(args)); }));
}

export async function base64(blob) {
  const url = await new Promise((ok, no) => { const r = new FileReader(); r.onload = () => ok(r.result); r.onerror = () => no(r.error); r.readAsDataURL(blob); });
  return url.slice(url.indexOf(',') + 1);
}
