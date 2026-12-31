export function h(tag, props = {}, ...kids) {
  const [name, ...cls] = tag.split('.');
  const el = document.createElement(name || 'div'); if (cls.length) el.className = cls.join(' ');
  for (const [k, v] of Object.entries(props)) {
    if (v == null || v === false) continue;
    if (k.startsWith('on')) el.addEventListener(k.slice(2), v); else if (k in el && k !== 'list' && k !== 'form') el[k] = v; else el.setAttribute(k, v === true ? '' : v);
  }
  el.append(...kids.flat().filter((x) => x != null && x !== false));
  return el;
}
export async function call(op, data = {}) {
  const r = await chrome.runtime.sendMessage({ ...data, op });
  if (!r) throw new Error('Keine Antwort. Bitte Seite neu laden.');
  if (r.error) throw Object.assign(new Error(r.error), { code: r.code });
  return r.value;
}
export async function copy(value, secret) { await navigator.clipboard.writeText(value); await call('copy', { value, secret }); }
export const initial = (s) => (s || '?').trim().replace(/^www\./, '').charAt(0).toUpperCase() || '?';
export const hue = (s) => [...(s || '')].reduce((a, c) => (a * 31 + c.charCodeAt(0)) % 6, 7);
export const avatar = (e) => h(`span.avatar.c${hue(e.title)}`, { ariaHidden: 'true' }, initial(e.title));
export function strength(p) { // grobe Schaetzung in Bit
  if (!p) return 0;
  const n = [[/[a-z]/, 26], [/[A-Z]/, 26], [/\d/, 10], [/[^A-Za-z0-9]/, 30]].reduce((a, [r, k]) => a + (r.test(p) ? k : 0), 0);
  return Math.min(p.length, new Set(p).size * 1.5) * Math.log2(n || 1);
}
export function meter(input) {
  const m = h('meter', { min: 0, max: 100, low: 45, high: 70, optimum: 100, ariaLabel: 'Stärke' }); const t = h('span.muted');
  const up = () => { const s = strength(input.value); m.value = Math.min(100, s); t.textContent = !input.value ? '' : s < 45 ? 'schwach' : s < 70 ? 'mittel' : 'stark'; };
  input.addEventListener('input', up); up();
  return h('div.meter', {}, m, t);
}
export function secretInput(props = {}) {
  const i = h('input', { type: 'password', autocomplete: 'off', spellcheck: false, ...props });
  const b = h('button.ghost', { type: 'button', onclick: () => { const s = i.type === 'password'; i.type = s ? 'text' : 'password'; b.textContent = s ? 'Verbergen' : 'Anzeigen'; } }, 'Anzeigen');
  return [i, h('div.with-btn', {}, i, b)];
}
