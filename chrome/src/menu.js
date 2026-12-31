import { h, call, avatar } from './ui.js';
const token = decodeURIComponent(location.hash.slice(1)); const root = document.getElementById('root');
// Schutz gegen Seiten, die diese Auswahl unsichtbar machen oder ueberdecken und dir einen Klick
// unterschieben: Chrome meldet, ob der Rahmen wirklich sichtbar ist. Vorher zaehlt kein Klick.
let since = 0;
new IntersectionObserver((es) => { const e = es[es.length - 1]; since = e.isVisible ? since || performance.now() : 0; document.body.classList.toggle('ready', !!since); }, { threshold: [0.99], trackVisibility: true, delay: 100 }).observe(document.documentElement);
const note = h('p.note', { hidden: true }, 'Zur Sicherheit blockiert, weil die Seite diese Auswahl verdeckt. Nutze das Symbol oben rechts in Chrome.');
const safe = (fn) => async (ev) => {
  ev.preventDefault();
  if (!ev.isTrusted) return;
  if (!since || performance.now() - since < 250) { note.hidden = false; return; }
  try { await fn(ev); } catch (e) { note.textContent = e.message; note.hidden = false; }
};
const send = (op, d) => call(op, { token, ...d });
const row = (icon, a, b, fn) => h('button.row', { type: 'button', onclick: safe(fn) }, icon, h('span.txt', {}, h('b', {}, a), b && h('small', {}, b)));
const sym = (s) => h('span.avatar.sym', {}, s);

const d = await send('data').catch(() => null);
if (d?.kind === 'save') {
  const user = h('input', { value: d.username, ariaLabel: 'Benutzername', placeholder: 'Benutzername' });
  const list = h('select', { ariaLabel: 'Liste' }, d.lists.map((l) => h('option', { value: l.id }, l.name)));
  root.append(h('div.save', {},
    h('strong', {}, d.update ? 'Passwort aktualisieren?' : 'Login speichern?'), h('span.muted', {}, d.site),
    user, d.unlocked && !d.update ? list : null,
    h('div.btns', {},
      d.unlocked ? h('button.primary', { onclick: safe(() => send('save', { listId: list.value, username: user.value })) }, d.update ? 'Aktualisieren' : 'Speichern')
        : h('button.primary', { onclick: safe(async () => { await send('unlock'); }) }, 'Entsperren'),
      h('button', { onclick: safe(() => send('close')) }, 'Nicht jetzt'),
      d.unlocked && !d.update ? h('button.ghost', { onclick: safe(() => send('never')) }, 'Nie hier') : null)));
  // nach dem Entsperren im Symbol-Fenster die Leiste neu aufbauen
  if (!d.unlocked) { const t = setInterval(async () => { const n = await send('data').catch(() => null); if (!n) clearInterval(t); else if (n.unlocked) { clearInterval(t); location.reload(); } }, 1000); }
} else if (d) {
  root.append(h('header', {}, h('span', {}, 'Passwörter'), h('span.muted', {}, d.site)));
  if (!d.unlocked) root.append(row(sym('🔒'), 'Tresor entsperren', 'Dann hier klicken und auswählen', () => send('unlock')));
  else {
    const box = h('div.rows', {}, d.entries.map((e) => row(avatar(e), e.username || '(ohne Benutzername)', e.title, () => send('pick', { id: e.id }))));
    if (d.entries.length) root.append(box); else root.append(h('p.empty', {}, 'Für diese Seite ist nichts gespeichert.'));
    root.append(d.kind === 'new' ? row(sym('✦'), 'Sicheres Passwort erzeugen', null, () => send('generate')) : row(sym('☰'), 'Passwörter verwalten', null, () => send('manage')));
  }
}
root.append(note);
