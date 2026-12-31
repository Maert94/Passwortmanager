import { h, call, copy, avatar, secretInput, meter } from './ui.js';
import { toB64 } from './vault.js';
const root = document.getElementById('root'); const dlg = document.getElementById('dialog'); const toastEl = document.getElementById('toast');
let st; let list = 'all'; let query = ''; let current = null; let picked = new Set();
const toast = (m) => { toastEl.textContent = m; toastEl.classList.add('on'); clearTimeout(toast.t); toast.t = setTimeout(() => toastEl.classList.remove('on'), 3500); };
const field = (label, el, hint) => h('label.field', {}, h('span', {}, label), el, hint && h('small.muted', {}, hint));
const act = (fn) => async (ev) => { ev?.preventDefault?.(); const b = ev?.submitter || ev?.currentTarget; if (b) b.disabled = true; try { await fn(ev); } catch (e) { if (e.code === 'LOCKED') await load(); else toast(e.message); } finally { if (b) b.disabled = false; } };
async function load() { st = await call('state'); if (!st.unlocked) { current = null; picked.clear(); if (dlg.open) dlg.close(); } render(); }
chrome.runtime.onMessage.addListener((m) => { if (m.event === 'locked' || m.event === 'changed') load(); if (m.event === 'nas') nasLine(); });
async function nasLine() { st.nas = (await call('state')).nas; const b = document.getElementById('nas'); if (b) b.replaceWith(nasButton()); }
const clock = (t) => new Date(t).toLocaleTimeString('de-CH', { hour: '2-digit', minute: '2-digit' });
function nasText() {
  if (!st.nasInfo) return null; const n = st.nas;
  if (!n) return 'Abgleich läuft …';
  return n.state === 'ok' ? `Aktuell, ${clock(n.at)}` : n.state === 'offline' ? 'Offline. Wird automatisch nachgeholt.' : n.message;
}
const nasButton = () => h(`button.nav.nas${['error', 'code'].includes(st.nas?.state) ? '.bad' : ''}`, { id: 'nas', onclick: nasDialog }, h('span', {}, 'Synology-NAS', st.nasInfo ? h('small', {}, nasText()) : null));

function modal(title, ...kids) { dlg.replaceChildren(h('div.head', {}, h('h2', {}, title), h('button.ghost', { onclick: () => dlg.close(), ariaLabel: 'Schliessen' }, '✕')), ...kids.filter(Boolean)); if (!dlg.open) dlg.showModal(); }
function form(title, body, label, fn, danger) {
  const e = h('p.error', { role: 'alert' });
  modal(title, h('form', { onsubmit: async (ev) => { ev.preventDefault(); ev.submitter.disabled = true; e.textContent = ''; try { await fn(); } catch (x) { e.textContent = x.message; } ev.submitter.disabled = false; } }, ...body, e, h('div.btns', {}, h(`button.${danger ? 'danger' : 'primary'}`, { type: 'submit' }, label), h('button', { type: 'button', onclick: () => dlg.close() }, 'Abbrechen'))));
}
const readFile = (accept) => new Promise((res) => { const i = h('input', { type: 'file', accept, onchange: () => res(i.files[0]) }); i.click(); });

// ---- Einrichten und Entsperren ----
function newCode() {
  const [a, wa] = secretInput({ autocomplete: 'new-password' }); const [b, wb] = secretInput({ autocomplete: 'new-password' });
  return { nodes: [field('Neuer Code', wa, 'Mindestens 10 Zeichen. Gut merkbar und stark: vier zufällige Wörter.'), meter(a), field('Code wiederholen', wb)], value() { if (a.value !== b.value) throw new Error('Die beiden Codes sind verschieden.'); return a.value; } };
}
const gate = (...k) => root.replaceChildren(h('main.gate', {}, h('img', { src: 'icon128.png', alt: '', width: 64, height: 64 }), ...k));
function setup() {
  const c = newCode();
  gate(h('h1', {}, 'Tresor einrichten'), h('p', {}, 'Deine Passwörter werden verschlüsselt nur auf diesem PC gespeichert.'),
    h('form', { onsubmit: act(async () => { await call('create', { code: c.value() }); await load(); toast('Tresor angelegt.'); }) }, ...c.nodes, h('p.warn', {}, 'Wichtig: Niemand kann den Code zurücksetzen. Ohne ihn sind die Passwörter verloren. Notiere ihn an einem sicheren Ort.'), h('button.primary', { type: 'submit' }, 'Tresor anlegen')),
    h('div.btns', {}, h('button', { onclick: nasDialog }, 'Von der NAS holen'), h('button', { onclick: syncDialog }, 'Vom Handy übernehmen'), h('button', { onclick: act(restore) }, 'Sicherung einlesen')));
}
function unlock() {
  const [i, w] = secretInput({ ariaLabel: 'Code' }); const e = h('p.error', { role: 'alert' });
  gate(h('h1', {}, 'Tresor entsperren'), h('form', { onsubmit: async (ev) => { ev.preventDefault(); ev.submitter && (ev.submitter.disabled = true); e.textContent = ''; try { await call('unlock', { code: i.value }); await load(); } catch (x) { e.textContent = x.message; i.select(); } if (ev.submitter) ev.submitter.disabled = false; } }, field('Dein Code', w), e, h('button.primary', { type: 'submit' }, 'Entsperren'))); i.focus();
}

// ---- Hauptansicht ----
const entries = () => { const w = query.trim().toLowerCase(); return st.model.entries.filter((e) => (list === 'trash' ? e.trashed : !e.trashed && (list === 'all' || e.listId === list)) && (!w || `${e.title} ${e.username} ${e.url} ${e.notes}`.toLowerCase().includes(w))).sort((a, b) => a.title.localeCompare(b.title, 'de')); };
let rowsEl; let detailEl; let bulkEl;
function render() {
  if (!st.exists) return setup();
  if (!st.unlocked) return unlock();
  const m = st.model; if (!['all', 'trash'].includes(list) && !m.lists.some((l) => l.id === list)) list = 'all';
  const count = (f) => m.entries.filter(f).length;
  const nav = (id, name, n) => h(`button.nav${list === id ? '.on' : ''}`, { onclick: () => { list = id; picked.clear(); current = null; render(); } }, h('span', {}, name), h('span.count', {}, String(n)));
  const search = h('input', { type: 'search', placeholder: 'Suchen', ariaLabel: 'Suchen', value: query, oninput: () => { query = search.value; drawRows(); } });
  rowsEl = h('div.rows'); detailEl = h('section.detail'); bulkEl = h('div.bulk');
  const own = m.lists.find((l) => l.id === list);
  root.replaceChildren(h('div.app', {},
    h('aside', {}, h('div.brand', {}, h('img', { src: 'icon48.png', alt: '', width: 28, height: 28 }), 'Passwörter'),
      nav('all', 'Alle', count((e) => !e.trashed)), h('h3', {}, 'Listen'), m.lists.map((l) => nav(l.id, l.name, count((e) => e.listId === l.id))),
      h('button.nav.add', { onclick: () => listDialog() }, '+ Neue Liste'), nav('trash', 'Papierkorb', count((e) => e.trashed)), h('div.grow'),
      st.needsBackup && !st.nasInfo && m.entries.length ? h('button.hint', { onclick: act(backup) }, 'Änderungen noch nicht gesichert. Sicherung speichern') : null,
      nasButton(), h('button.nav', { onclick: syncDialog }, 'Mit Handy abgleichen'), h('button.nav', { onclick: settingsDialog }, 'Einstellungen'), h('button.nav', { onclick: act(() => call('lock')) }, 'Sperren')),
    h('section.list', {}, h('div.bar', {}, search, h('button.primary', { onclick: () => edit({ listId: own?.id || m.lists[0].id, title: '', username: '', password: '', url: '', extraUrls: [], notes: '' }) }, '+ Neu')),
      own ? h('div.sub', {}, h('strong', {}, own.name), h('button.link', { onclick: () => listDialog(own) }, 'Umbenennen'), h('button.link', { onclick: () => removeList(own) }, 'Löschen')) : null, bulkEl, rowsEl), detailEl));
  drawRows(); drawDetail();
}
function drawRows() {
  const es = entries();
  rowsEl.replaceChildren(...(es.length ? es.map((e) => h(`div.row${e.id === current ? '.on' : ''}`, {}, h('input', { type: 'checkbox', checked: picked.has(e.id), ariaLabel: `${e.title} auswählen`, onchange: (ev) => { ev.target.checked ? picked.add(e.id) : picked.delete(e.id); drawBulk(); } }),
    h('button.open', { onclick: () => { current = e.id; drawRows(); drawDetail(); } }, avatar(e), h('span.txt', {}, h('b', {}, e.title || '(ohne Titel)'), h('small', {}, e.username || ' '))))) : [st.model.entries.length ? h('p.empty', {}, 'Nichts gefunden.') : h('div.empty', {}, h('p', {}, 'Noch keine Passwörter gespeichert.'), h('button', { onclick: importDialog }, 'Aus Google importieren'))]));
  drawBulk();
}
function drawBulk() {
  if (!picked.size) return bulkEl.replaceChildren(); const ids = () => [...picked]; const done = async (m) => { picked.clear(); current = null; await load(); toast(m); };
  const to = h('select', { ariaLabel: 'Verschieben nach', onchange: act(async () => { const n = picked.size; const name = to.selectedOptions[0].textContent; await call('move', { ids: ids(), listId: to.value }); await done(`${n} nach „${name}“ verschoben.`); }) }, h('option', { value: '' }, list === 'trash' ? 'Wiederherstellen in …' : 'Verschieben nach …'), st.model.lists.map((l) => h('option', { value: l.id }, l.name)));
  bulkEl.replaceChildren(h('span', {}, `${picked.size} ausgewählt`), h('button.link', { onclick: () => { entries().forEach((e) => picked.add(e.id)); drawRows(); } }, 'Alle'), to,
    list === 'trash' ? h('button.danger.small', { onclick: () => form('Endgültig löschen?', [h('p', {}, `${picked.size} Einträge werden unwiderruflich gelöscht, beim nächsten Abgleich auch auf dem Handy.`)], 'Endgültig löschen', async () => { await call('destroy', { ids: ids() }); dlg.close(); await done('Gelöscht.'); }, true) }, 'Endgültig löschen')
      : h('button.small', { onclick: act(async () => { await call('trash', { ids: ids() }); await done('In den Papierkorb verschoben.'); }) }, 'Löschen'));
}
function drawDetail() {
  const e = st.model.entries.find((x) => x.id === current); if (!e) return detailEl.replaceChildren(h('p.empty', {}, 'Wähle links einen Eintrag.'));
  const pw = h('span.secret', {}, '••••••••••••'); let vis = false;
  const line = (l, v, ...b) => h('div.line', {}, h('span.muted', {}, l), h('div', {}, v, ...b));
  const cp = (v, s) => h('button.small', { onclick: act(async () => { await copy(v, s); toast(s ? 'Kopiert. Wird in 30 Sekunden wieder entfernt.' : 'Kopiert.'); }) }, 'Kopieren');
  const link = /^https?:\/\//i.test(e.url) ? e.url : /^[\w-]+(\.[\w-]+)+/.test(e.url) ? `https://${e.url}` : null;
  detailEl.replaceChildren(...[h('div.title', {}, avatar(e), h('h2', {}, e.title || '(ohne Titel)')),
    line('Benutzername', h('span', {}, e.username || '–'), e.username && cp(e.username)),
    line('Passwort', pw, h('button.small', { onclick: (ev) => { vis = !vis; pw.textContent = vis ? e.password : '••••••••••••'; ev.target.textContent = vis ? 'Verbergen' : 'Anzeigen'; } }, 'Anzeigen'), cp(e.password, true)),
    line('Adresse', link ? h('a', { href: link, target: '_blank', rel: 'noreferrer' }, e.url) : h('span', {}, e.url || '–')), e.extraUrls.length ? line('Weitere Adressen', h('span.pre', {}, e.extraUrls.join('\n'))) : null,
    e.notes ? line('Notizen', h('span.pre', {}, e.notes)) : null, line('Liste', h('span', {}, e.trashed ? 'Papierkorb' : st.model.lists.find((l) => l.id === e.listId)?.name)), line('Geändert', h('span', {}, new Date(e.modified).toLocaleString('de-CH', { dateStyle: 'medium', timeStyle: 'short' }))),
    h('div.btns', {}, e.trashed ? null : h('button.primary', { onclick: () => edit(e) }, 'Bearbeiten'), e.historyCount ? h('button', { onclick: act(async () => { const hs = await call('history', { id: e.id }); modal('Frühere Passwörter', ...hs.map((x) => h('div.line', {}, h('span.muted', {}, new Date(x.modified).toLocaleString('de-CH')), h('div', {}, h('span.secret', {}, x.password || '–'), cp(x.password, true))))); }) }, 'Verlauf') : null,
      e.trashed ? null : h('button', { onclick: act(async () => { await call('trash', { ids: [e.id] }); current = null; await load(); toast('In den Papierkorb verschoben.'); }) }, 'Löschen'))].filter(Boolean));
}
function edit(e) {
  const i = (v, p) => h('input', { value: v, autocomplete: 'off', ...p }); const t = i(e.title); const u = i(e.username); const url = i(e.url, { placeholder: 'https://…' }); const [p, pw] = secretInput({ value: e.password }); const n = h('textarea', { rows: 3, value: e.notes }); const x = h('textarea', { rows: 2, value: e.extraUrls.join('\n') });
  const l = h('select', {}, st.model.lists.map((k) => h('option', { value: k.id, selected: k.id === e.listId }, k.name)));
  form(e.id ? 'Eintrag bearbeiten' : 'Neuer Eintrag', [field('Titel', t), field('Liste', l), field('Adresse', url), field('Benutzername', u), field('Passwort', pw), h('div.gen', {}, meter(p), h('button.small', { type: 'button', onclick: act(async () => { p.value = await call('generate', { length: 20 }); p.type = 'text'; p.dispatchEvent(new Event('input')); }) }, 'Sicheres Passwort erzeugen')), field('Notizen', n), h('details', {}, h('summary', {}, 'Weitere Adressen'), field('Eine pro Zeile', x))], 'Speichern', async () => {
    if (!t.value.trim() && !url.value.trim()) throw new Error('Bitte einen Titel oder eine Adresse eingeben.');
    current = await call('saveEntry', { entry: { id: e.id, listId: l.value, title: t.value.trim() || url.value.trim(), username: u.value, password: p.value, url: url.value.trim(), notes: n.value, extraUrls: x.value.split('\n').map((s) => s.trim()).filter(Boolean) } });
    if (list !== 'all') list = l.value; dlg.close(); await load(); toast('Gespeichert.');
  }); t.focus();
}
function listDialog(l) { const n = h('input', { value: l?.name || '' }); form(l ? 'Liste umbenennen' : 'Neue Liste', [field('Name', n)], 'Speichern', async () => { const id = await call(l ? 'renameList' : 'addList', { id: l?.id, name: n.value }); if (!l) list = id; dlg.close(); await load(); }); n.focus(); }
function removeList(l) { form(`Liste „${l.name}“ löschen?`, [h('p', {}, 'Ihre Einträge kommen in den Papierkorb.')], 'Löschen', async () => { await call('removeList', { id: l.id }); dlg.close(); await load(); }, true); }

// ---- Import, Sicherung, Abgleich, Einstellungen ----
function importDialog() {
  let file; const l = h('select', {}, st.model.lists.map((k) => h('option', { value: k.id }, k.name))); const f = h('input', { type: 'file', accept: '.csv', onchange: () => { [file] = f.files; } });
  form('Aus Google importieren', [h('ol', {}, h('li', {}, 'In Chrome die Adresse chrome://password-manager/settings öffnen.'), h('li', {}, '„Passwörter exportieren“ wählen und die Datei speichern.'), h('li', {}, 'Die Datei hier auswählen.')), field('Export-Datei (CSV)', f), field('In diese Liste', l, 'Du kannst danach mehrere Einträge auf einmal verschieben.')], 'Importieren', async () => {
    if (!file) throw new Error('Bitte eine Datei auswählen.');
    const r = await call('importCsv', { csv: await file.text(), listId: l.value }); await load();
    modal('Import fertig', h('p', {}, `${r.added} Passwörter übernommen${r.skipped ? `, ${r.skipped} waren schon da` : ''}.`), h('p.warn', {}, `Lösche jetzt die Datei „${file.name}“ und leere den Papierkorb von Windows. Darin stehen alle Passwörter im Klartext.`), h('div.btns', {}, h('button.primary', { onclick: () => dlg.close() }, 'Verstanden')));
  });
}
async function backup() {
  const b64 = await call('backup'); const url = URL.createObjectURL(new Blob([Uint8Array.from(atob(b64), (c) => c.charCodeAt(0))]));
  h('a', { href: url, download: `Passwoerter-${new Date().toISOString().slice(0, 10)}.kdbx` }).click(); setTimeout(() => URL.revokeObjectURL(url), 60000); await load(); toast('Verschlüsselte Sicherung gespeichert.');
}
async function restore() {
  const f = await readFile('.kdbx'); if (!f) return; const [i, w] = secretInput();
  form('Sicherung einlesen', [h('p', {}, f.name), field('Code dieser Sicherung', w)], 'Einlesen', async () => { await call('restore', { file: toB64(new Uint8Array(await f.arrayBuffer())), code: i.value }); dlg.close(); await load(); toast('Sicherung eingelesen.'); }); i.focus();
}
async function syncDialog() {
  const info = await call('syncInfo'); const a = h('input', { value: info.address, placeholder: '192.168.1.23' }); const c = h('input', { placeholder: info.paired ? 'Gespeichert. Nur bei neuem Code ausfüllen.' : 'K7QF-2MXD-9RTA-4HWZ', autocomplete: 'off', spellcheck: false }); const [pc, w] = secretInput(); const extra = field('Code vom Handy', w); extra.hidden = true;
  form('Mit Handy abgleichen', [h('p', {}, 'Öffne auf dem Handy in der App „Abgleich“. Beide Geräte müssen im selben WLAN sein.'), field('Adresse, die das Handy anzeigt', a), field('Kopplungscode', c), extra], 'Abgleichen', async () => {
    let r; try { r = await call('sync', { address: a.value, pairing: c.value, phoneCode: extra.hidden ? '' : pc.value }); } catch (e) { if (e.code === 'PHONE_CODE') { extra.hidden = false; pc.focus(); } throw e; }
    await load(); const t = { sent: 'Der Tresor ist jetzt auf dem Handy. Gib dort deinen Code ein.', received: 'Der Tresor vom Handy ist jetzt auf diesem PC.', merged: 'Handy und PC sind auf demselben Stand.' }[r.result];
    modal('Abgleich fertig', h('p', {}, t), r.needsCode ? h('p.warn', {}, 'Auf dem Handy bitte den Code dieses PCs eingeben. Er gilt jetzt auf beiden Geräten.') : null, h('div.btns', {}, h('button.primary', { onclick: () => dlg.close() }, 'Fertig')));
  });
}
function nasDialog() {
  if (st.nasInfo) {
    if (st.nas?.state === 'code') { const [i, w] = secretInput(); form('Neuer Code auf der NAS', [h('p', {}, 'Auf einem anderen Gerät wurde der Code geändert. Gib den neuen Code ein, er gilt dann auch hier.'), field('Neuer Code', w)], 'Übernehmen', async () => { await call('nasCode', { code: i.value }); dlg.close(); await load(); toast('Der neue Code gilt jetzt auch hier.'); }); i.focus(); return; }
    modal('Synology-NAS', h('p', {}, nasText()), h('p.muted', {}, `${st.nasInfo.base || st.nasInfo.address}/${st.nasInfo.folder}, Benutzer ${st.nasInfo.user}`), st.nasInfo.base?.startsWith('http:') ? h('p.muted', {}, 'Der Tresor ist immer verschlüsselt. Das NAS-Passwort geht im Heimnetz unverschlüsselt über die Leitung, darum am besten einen eigenen NAS-Benutzer nur für diesen Ordner verwenden.') : null,
      h('div.btns', {}, h('button.primary', { onclick: act(async () => { await call('nasNow'); await load(); nasDialog(); }) }, 'Jetzt abgleichen'), h('button', { onclick: act(async () => { await call('nasOff'); dlg.close(); await load(); toast('Getrennt. Die Datei auf der NAS bleibt liegen.'); }) }, 'Auf diesem PC trennen'))); return;
  }
  const a = h('input', { placeholder: '192.168.1.10' }); const f = h('input', { placeholder: 'passwoerter' }); const u = h('input', { autocomplete: 'off' }); const [p, pw] = secretInput(); const [c, cw] = secretInput(); const code = field('Code des Tresors auf der NAS', cw); code.hidden = st.exists;
  form(st.exists ? 'Mit Synology-NAS verbinden' : 'Von der NAS holen', [h('p', {}, 'Der verschlüsselte Tresor liegt dann auch auf der NAS und bleibt auf allen Geräten aktuell. Ohne Verbindung arbeitest du mit der Kopie auf dem Gerät weiter.'), field('Adresse der NAS', a), field('Gemeinsamer Ordner', f), field('NAS-Benutzer', u), field('NAS-Passwort', pw), code], 'Verbinden', async () => {
    try { await call('nasConnect', { cfg: { address: a.value, folder: f.value, user: u.value, password: p.value }, code: code.hidden ? '' : c.value }); } catch (e) { if (e.code === 'NAS_CODE') { code.hidden = false; c.focus(); } throw e; }
    dlg.close(); await load(); toast('Verbunden. Ab jetzt gleicht sich alles automatisch ab.');
  }); a.focus();
}
async function settingsDialog() {
  const lockSel = h('select', { onchange: act(async () => { await call('setSettings', { settings: { autolock: +lockSel.value } }); st = await call('state'); }) }, [[1, '1 Minute'], [5, '5 Minuten'], [10, '10 Minuten'], [30, '30 Minuten'], [60, '1 Stunde'], [0, 'Erst beim Schliessen von Chrome']].map(([v, n]) => h('option', { value: v, selected: v === st.settings.autolock }, n)));
  const priv = await chrome.permissions.contains({ permissions: ['privacy'] }); const off = priv && !(await chrome.privacy.services.passwordSavingEnabled.get({})).value;
  const g = h('input', { type: 'checkbox', checked: off, onchange: async () => { try { if (!(await chrome.permissions.request({ permissions: ['privacy'] }))) { g.checked = !g.checked; return; } const s = chrome.privacy.services.passwordSavingEnabled; if (g.checked) await s.set({ value: false }); else await s.clear({}); toast(g.checked ? 'Chrome fragt nicht mehr nach dem Speichern.' : 'Zurückgestellt.'); } catch (e) { g.checked = !g.checked; toast(e.message); } } });
  const never = await call('never');
  modal('Einstellungen', field('Automatisch sperren nach', lockSel, 'Beim Sperren von Windows sperrt sich auch der Tresor.'), h('label.check', {}, g, h('span', {}, 'Speichern im Google Passwortmanager abschalten')),
    h('div.stack', {}, h('button', { onclick: importDialog }, 'Aus Google importieren (CSV)'), h('button', { onclick: act(backup) }, 'Verschlüsselte Sicherung speichern'), h('button', { onclick: act(restore) }, 'Sicherung einlesen'), h('button', { onclick: pinDialog }, st.hasPin ? 'Zahlencode für das Handy ändern oder zurücksetzen' : 'Zahlencode für das Handy festlegen'), h('button', { onclick: codeDialog }, 'Code ändern')),
    never.length ? h('details', {}, h('summary', {}, `Seiten ohne Speichern-Frage (${never.length})`), never.map((s) => h('div.line', {}, h('div', {}, h('span', {}, s), h('button.small', { onclick: act(async () => { await call('setNever', { site: s, on: false }); await settingsDialog(); }) }, 'Entfernen'))))) : null, h('p.muted', {}, 'Die Sicherung ist eine normale KDBX-Datei. Sie lässt sich mit deinem Code auch in KeePassXC öffnen.'), h('p.muted', { id: 'version' }, `Version ${chrome.runtime.getManifest().version}`));
}
function pinDialog() {
  const opt = { inputMode: 'numeric', maxLength: 4, autocomplete: 'new-password' }; const [a, wa] = secretInput(opt); const [b, wb] = secretInput(opt);
  form('Zahlencode für das Handy', [h('p', {}, 'Mit diesen 4 Zahlen und deinem Fingerabdruck öffnest du die App auf dem Handy. Den bisherigen Zahlencode brauchst du dafür nicht.'), field('Neuer Zahlencode', wa), field('Zahlencode wiederholen', wb)], 'Speichern', async () => {
    if (a.value !== b.value) throw new Error('Die beiden Zahlencodes sind verschieden.');
    const r = await call('setPin', { pin: a.value }); await load();
    modal('Zahlencode gespeichert', h('p', {}, r === 'ok' ? 'Er liegt jetzt verschlüsselt auf der Synology. Öffne die App auf dem Handy im Heimnetz und gib den neuen Zahlencode ein.' : r === 'none' ? 'Gleiche jetzt das Handy ab. Danach gilt dort der neue Zahlencode.' : 'Die Synology ist gerade nicht erreichbar. Der neue Zahlencode wird automatisch nachgereicht.'), h('div.btns', {}, h('button.primary', { onclick: () => dlg.close() }, 'Fertig')));
  }); a.focus();
}
function codeDialog() { const [o, w] = secretInput(); const c = newCode(); form('Code ändern', [field('Bisheriger Code', w), ...c.nodes, h('p.muted', {}, 'Danach fragen deine anderen Geräte beim nächsten Abgleich nach dem neuen Code. Alte Sicherungen behalten den alten Code.')], 'Code ändern', async () => { await call('changeCode', { oldCode: o.value, code: c.value() }); dlg.close(); await load(); toast('Code geändert.'); }); }
load();
