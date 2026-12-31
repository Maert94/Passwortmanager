import { h, call, copy, avatar, secretInput } from './ui.js';
const root = document.getElementById('root'); const show = (...k) => root.replaceChildren(...k);
const err = h('p.error', { role: 'alert' });
const openBtn = (label) => h('button', { onclick: async () => { await call('openApp'); close(); } }, label);
async function main() {
  const s = await call('state');
  if (!s.exists) return show(h('h1', {}, 'Passwörter'), h('p', {}, 'Es gibt noch keinen Tresor auf diesem PC.'), openBtn('Jetzt einrichten'));
  if (!s.unlocked) {
    const [i, wrap] = secretInput({ ariaLabel: 'Code', placeholder: 'Dein Code' }); const b = h('button.primary', { type: 'submit' }, 'Entsperren');
    show(h('h1', {}, 'Tresor entsperren'), h('form', { onsubmit: async (e) => {
      e.preventDefault(); b.disabled = true; err.textContent = '';
      try { await call('unlock', { code: i.value }); await main(); } catch (x) { err.textContent = x.message; i.select(); } b.disabled = false;
    } }, wrap, b, err)); i.focus(); return;
  }
  const t = await call('forTab'); const all = s.model.entries.filter((e) => !e.trashed); const listName = Object.fromEntries(s.model.lists.map((l) => [l.id, l.name]));
  const q = h('input', { type: 'search', placeholder: 'Alle Passwörter durchsuchen', ariaLabel: 'Suchen' }); const out = h('div.rows');
  const line = (e, canFill) => { const f = all.find((x) => x.id === e.id); return h('div.row', {}, avatar(e), h('span.txt', {}, h('b', {}, e.title || '(ohne Titel)'), h('small', {}, [e.username, listName[f.listId]].filter(Boolean).join(' · '))),
    canFill ? h('button.primary.small', { onclick: async () => { try { await call('fillTab', { tabId: t.tabId, id: e.id }); close(); } catch { err.textContent = 'Eintragen ging hier nicht. Bitte die Seite neu laden.'; } } }, 'Eintragen') : null,
    h('button.small', { title: 'Passwort kopieren', onclick: async (ev) => { await copy(f.password, true); ev.target.textContent = 'Kopiert'; } }, 'Kopieren')); };
  const draw = () => { const w = q.value.trim().toLowerCase(); const hit = w ? all.filter((e) => `${e.title} ${e.username} ${e.url}`.toLowerCase().includes(w)).slice(0, 30) : t.entries;
    out.replaceChildren(...(hit.length ? hit.map((e) => line(e, t.entries.some((x) => x.id === e.id))) : [h('p.empty', {}, w ? 'Nichts gefunden.' : t.site ? `Für ${t.site} ist nichts gespeichert.` : 'Hier gibt es nichts einzutragen.')])); };
  q.addEventListener('input', draw);
  show(h('header', {}, h('h1', {}, t.site || 'Passwörter')), q, out, err, h('div.btns', {}, openBtn('Alle verwalten'), h('button.ghost', { onclick: async () => { await call('lock'); close(); } }, 'Sperren'))); draw(); q.focus();
}
main().catch((e) => show(h('p.error', {}, e.message)));
