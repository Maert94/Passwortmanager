// Besitzt als einziger Teil den entsperrten Tresor. Alle anderen Seiten fragen hier an.
import { Vault, credentialsFor, credentialsToHash, credentialsFromHash, codeProblem, toB64, fromB64, WrongCodeError } from './vault.js';
import { matching, siteOf, entryScore } from './match.js';
import { rowsFromCsv } from './csv.js';
import { generate } from './generator.js';
import { Nas, connect } from './nas.js';
import { PhoneClient, normalizePairing } from './sync.js';

const S = chrome.storage.session; const L = chrome.storage.local;
const DEFAULTS = { autolock: 10, onlyHttpsHint: true };
let vault = null; // nur waehrend dieser Worker lebt; sonst aus dem Hash neu geoeffnet

const get = async (area, k) => (await area.get(k))[k];
const settings = async () => ({ ...DEFAULTS, ...(await get(L, 'settings')) });

// Aenderungen nacheinander ausfuehren, damit nie zwei Staende ueberkreuz gespeichert werden.
let queue = Promise.resolve();
const serial = (fn) => { const p = queue.then(fn); queue = p.catch(() => {}); return p; };

const locked = () => Object.assign(new Error('Der Tresor ist gesperrt.'), { code: 'LOCKED' });
const isUnlocked = async () => !!(await get(S, 'hash'));
const model = async () => { const m = await get(S, 'model'); if (!m) throw locked(); return m; };

async function openVault() {
  const hash = await get(S, 'hash'); if (!hash) throw locked();
  if (!vault) vault = await Vault.open(fromB64(await get(L, 'vault')), await credentialsFromHash(hash));
  return vault;
}
async function activate(v) {
  vault = v;
  await S.set({ hash: credentialsToHash(v.credentials), model: v.model(), active: Date.now() });
  await chrome.action.setBadgeText({ text: '' });
}
async function persist(v) {
  const bytes = await v.save();
  // Vor dem Ueberschreiben pruefen, dass sich die neue Datei wirklich wieder oeffnen laesst.
  const checked = await Vault.open(bytes, v.credentials);
  const old = await get(L, 'vault');
  await L.set({ vault: toB64(bytes), ...(old ? { previous: old } : {}), changedSinceBackup: true });
  if (await isUnlocked() || !old) await activate(checked);
}
const mutate = (fn) => serial(async () => {
  const v = await openVault();
  try { const r = await fn(v); await persist(v); soon(); return r ?? null; } catch (e) { vault = null; throw e; }
});
async function lock() {
  vault = null;
  await S.clear();
  chrome.runtime.sendMessage({ event: 'locked' }).catch(() => {});
}

chrome.alarms.create('tick', { periodInMinutes: 1 });
chrome.alarms.onAlarm.addListener(async (a) => {
  if (a.name === 'tick' && await isUnlocked()) {
    nasSync();
    const { autolock } = await settings();
    if (autolock && Date.now() - (await get(S, 'active') || 0) > autolock * 60000) await lock();
  }
  if (a.name === 'clip') await clearClipboard();
});
chrome.idle.onStateChanged.addListener((s) => { if (s === 'locked') lock(); });
const touch = () => S.set({ active: Date.now() });

// ---- Automatischer Abgleich mit der NAS ----
// Immer erst holen und zusammenfuehren, dann schreiben. Schreibt ein anderes Geraet gleichzeitig,
// wiederholt sich die Runde. Der lokale Stand bleibt stets vollstaendig, auch ohne Verbindung.
const nasState = async () => (await get(L, 'nas')) || {};
async function report(state, message) {
  const old = await get(S, 'nasStatus');
  await S.set({ nasStatus: { state, message, at: state === 'ok' ? Date.now() : old?.at } });
  chrome.runtime.sendMessage({ event: 'nas' }).catch(() => {});
}
const newCode = () => Object.assign(new Error('Auf der NAS gilt inzwischen ein anderer Code.'), { code: 'NAS_CODE' });
async function nasRound() {
  const cfg = (await serial(openVault)).nas(); const st = await nasState();
  if (!cfg) return false;
  if (!st.base) st.base = (await connect(cfg)).nas.base;
  const nas = new Nas(st.base, cfg);
  for (let i = 0; i < 6; i++) {
    const r = await nas.get(st.etag);
    const out = await serial(async () => {
      let v = await openVault();
      try {
        if (r.status === 200) {
          let other;
          try { other = await Vault.open(r.bytes, v.credentials); } catch (e) { throw e instanceof WrongCodeError ? newCode() : Object.assign(new Error('Die Datei auf der NAS ist beschädigt. Lösche sie dort, dann wird sie neu angelegt.'), { code: 'NAS' }); }
          st.digest = other.digest(); st.etag = r.etag;
          const before = v.digest();
          if (other.root.uuid.id === v.root.uuid.id) v.merge(other); else { other.merge(v); v = other; }
          if (v.digest() !== before) { await persist(v); chrome.runtime.sendMessage({ event: 'changed' }).catch(() => {}); v = await openVault(); }
        }
        if (r.status === 404) { st.digest = null; st.etag = null; }
        await L.set({ nas: st });
        const d = v.digest(); return d === st.digest ? null : { d, bytes: fromB64(await get(L, 'vault')) };
      } catch (e) { vault = null; throw e; }
    });
    if (!out) return true;
    if (await nas.put(out.bytes, st.etag, r.status === 404)) st.etag = null; // naechste Runde liest zurueck und prueft
  }
  throw Object.assign(new Error('Ein anderes Gerät schreibt gerade. Der Abgleich folgt gleich.'), { code: 'OFFLINE' });
}
let running = null; let again = false;
function nasSync() {
  if (running) { again = true; return running; }
  running = (async () => {
    try { do { again = false; if (await nasRound()) await report('ok'); } while (again); } catch (e) { if (e.code !== 'LOCKED') await report(e.code === 'OFFLINE' ? 'offline' : e.code === 'NAS_CODE' ? 'code' : 'error', e.message); } finally { running = null; }
  })();
  return running;
}
let soonTimer; const soon = () => { clearTimeout(soonTimer); soonTimer = setTimeout(nasSync, 800); };

// ---- Zwischenablage nach 30 Sekunden leeren ----
async function offscreen(msg) {
  if (!(await chrome.offscreen.hasDocument())) await chrome.offscreen.createDocument({ url: 'offscreen.html', reasons: ['CLIPBOARD'], justification: 'Kopierte Passwörter wieder aus der Zwischenablage entfernen' });
  return chrome.runtime.sendMessage({ target: 'offscreen', ...msg });
}
async function clearClipboard() {
  const clip = await get(S, 'clip'); await S.remove('clip');
  if (clip) await offscreen({ clear: clip }).catch(() => {});
  await chrome.offscreen.closeDocument().catch(() => {});
}

// ---- Befehle der eigenen Seiten (App-Fenster und Symbol-Fenster) ----
const app = {
  async state() {
    const v = await get(L, 'vault'); const unlocked = await isUnlocked();
    return { exists: !!v, unlocked, hasPin: unlocked ? await serial(async () => !!(await openVault()).pin()) : false, settings: await settings(), needsBackup: !!(await get(L, 'changedSinceBackup')), nas: (await get(S, 'nasStatus')) || null, nasInfo: unlocked ? await serial(async () => { const c = (await openVault()).nas(); return c && { address: c.address, folder: c.folder, user: c.user, base: (await nasState()).base }; }) : null, model: unlocked ? await model() : null };
  },
  create: ({ code }) => serial(async () => {
    if (await get(L, 'vault')) throw new Error('Es gibt schon einen Tresor.');
    const p = codeProblem(code); if (p) throw new Error(p);
    await persist(await Vault.create(code));
  }),
  unlock: ({ code }) => serial(async () => activate(await Vault.open(fromB64(await get(L, 'vault')), await credentialsFor(code)))).then(() => { nasSync(); }),
  lock,
  async changeCode({ oldCode, code }) {
    const p = codeProblem(code); if (p) throw new Error(p);
    const check = await Vault.open(fromB64(await get(L, 'vault')), await credentialsFor(oldCode));
    if (check.nas() && !(await nasRound())) throw new Error('Die NAS ist gerade nicht erreichbar.');
    await serial(async () => {
      const v = await Vault.open(fromB64(await get(L, 'vault')), await credentialsFor(oldCode));
      await v.setCode(code); const cfg = v.nas();
      if (cfg) { // zuerst auf die NAS, damit nie zwei Codes nebeneinander gelten
        const st = await nasState();
        if (!(await new Nas(st.base, cfg).put(await v.save(), st.etag, false))) throw new Error('Ein anderes Gerät hat gerade geschrieben. Bitte noch einmal versuchen.');
        await L.set({ nas: { ...st, etag: null } });
      }
      await persist(v);
      await L.remove('previous'); // der alte Stand liesse sich noch mit dem alten Code oeffnen
    });
    soon();
  },
  async setPin({ pin }) { // gilt am Handy, sobald es sich das naechste Mal abgleicht
    await mutate((v) => v.setPin(pin));
    if (!(await serial(async () => (await openVault()).nas()))) return 'none';
    await nasSync(); return (await get(S, 'nasStatus'))?.state;
  },
  async nasConnect({ cfg, code }) {
    const { nas, first } = await connect(cfg); const has = !!(await get(L, 'vault'));
    if (!has && first.status === 404) throw new Error('Auf der NAS liegt in diesem Ordner noch kein Tresor.');
    await serial(async () => {
      let v = has ? await openVault() : null;
      if (first.status === 404 && !(await nas.put(fromB64(await get(L, 'vault')), null, true))) throw new Error('Ein anderes Gerät hat gerade geschrieben. Bitte noch einmal versuchen.'); // zeigt auch gleich, ob der Ordner stimmt
      if (first.status === 200) {
        let other; const creds = code ? await credentialsFor(code) : v?.credentials;
        if (!creds) throw Object.assign(new Error('Bitte den Code eingeben.'), { code: 'NAS_CODE' });
        try { other = await Vault.open(first.bytes, creds); } catch (e) { throw e instanceof WrongCodeError ? Object.assign(new Error(code ? 'Dieser Code passt nicht zum Tresor auf der NAS.' : 'Auf der NAS liegt schon ein Tresor mit einem anderen Code. Bitte dessen Code eingeben. Er gilt dann auch hier.'), { code: 'NAS_CODE' }) : e; }
        if (v) other.merge(v);
        v = other;
      }
      v.setNas({ address: cfg.address.trim(), folder: cfg.folder.trim(), user: cfg.user, password: cfg.password });
      vault = null; await persist(v); await L.set({ nas: { base: nas.base } });
    });
    await nasRound(); await report('ok');
    return { base: nas.base };
  },
  async nasCode({ code }) { const cfg = (await serial(openVault)).nas(); return app.nasConnect({ cfg, code }); },
  async nasNow() { await nasSync(); return get(S, 'nasStatus'); },
  async nasOff() { await serial(async () => { const v = await openVault(); v.setNas(null); await persist(v); await L.remove('nas'); await S.remove('nasStatus'); }); },
  saveEntry: ({ entry }) => mutate((v) => v.saveEntry(entry)),
  history: ({ id }) => serial(async () => (await openVault()).history(id)),
  move: ({ ids, listId }) => mutate((v) => v.moveEntries(ids, listId)),
  trash: ({ ids }) => mutate((v) => v.trashEntries(ids)),
  destroy: ({ ids }) => mutate((v) => v.destroyEntries(ids)),
  addList: ({ name }) => mutate((v) => v.addList(name)),
  renameList: ({ id, name }) => mutate((v) => v.renameList(id, name)),
  removeList: ({ id }) => mutate((v) => v.removeList(id)),
  importCsv: ({ csv, listId }) => mutate((v) => v.importRows(rowsFromCsv(csv), listId)),
  never: () => serial(async () => (await openVault()).neverSites()),
  setNever: ({ site, on }) => mutate((v) => v.setNever(site, on)),
  generate: (o) => generate(o),
  async setSettings({ settings: s }) { await L.set({ settings: { ...(await settings()), ...s } }); },
  // Sicherung = die verschluesselte KDBX-Datei
  async backup() { await L.set({ changedSinceBackup: false }); return get(L, 'vault'); },
  restore: ({ file, code }) => serial(async () => {
    const other = await Vault.open(fromB64(file), await credentialsFor(code));
    if (!(await get(L, 'vault'))) { await persist(other); return 'restored'; }
    const v = await openVault(); const r = v.merge(other); await persist(v); soon(); return r;
  }),
  async copy({ value, secret }) { await S.set({ clip: secret ? value : null }); if (secret) chrome.alarms.create('clip', { delayInMinutes: 0.5 }); },
  async syncInfo() { const s = await get(L, 'sync'); return { address: s?.address || '', paired: !!s }; },
  sync: ({ address, pairing, phoneCode }) => serial(async () => {
    const saved = await get(L, 'sync');
    const code = pairing ? normalizePairing(pairing) : saved?.pairing;
    if (!code) throw new Error('Bitte den Kopplungscode vom Handy eingeben.');
    const phone = new PhoneClient(address, code);
    const info = await phone.hello();
    await L.set({ sync: { address: address.trim(), pairing: code } });
    const has = !!(await get(L, 'vault'));
    if (!has && !info.hasVault) throw new Error('Auf beiden Geräten gibt es noch keinen Tresor. Bitte zuerst hier einen anlegen.');
    if (!info.hasVault) { await openVault(); await phone.put(fromB64(await get(L, 'vault')), info.rev); return { result: 'sent' }; }
    const remote = await phone.get();
    const creds = phoneCode ? await credentialsFor(phoneCode) : has ? (await openVault()).credentials : null;
    if (!creds) throw Object.assign(new Error('Bitte den Code eingeben, den du auf dem Handy benutzt.'), { code: 'PHONE_CODE' });
    let other;
    try { other = await Vault.open(remote.vault, creds); } catch (e) {
      if (e instanceof WrongCodeError) throw Object.assign(new Error(phoneCode ? 'Der Code vom Handy ist falsch.' : 'Auf dem Handy gilt ein anderer Code. Bitte den Code vom Handy eingeben.'), { code: 'PHONE_CODE' });
      throw e;
    }
    if (!has) { await persist(other); return { result: 'received' }; }
    const v = await openVault(); const before = v.model().entries.length;
    try { v.merge(other); await persist(v); } catch (e) { vault = null; throw e; }
    soon();
    const r = await phone.put(fromB64(await get(L, 'vault')), remote.rev);
    return { result: 'merged', added: v.model().entries.length - before, needsCode: !!r.needsCode };
  }),
  // Symbol-Fenster: passende Logins fuer den aktiven Tab
  async forTab() {
    const [tab] = await chrome.tabs.query({ active: true, currentWindow: true });
    if (!tab?.url || !/^https?:/.test(tab.url)) return { site: null, entries: [] };
    return { tabId: tab.id, site: siteOf(tab.url), entries: matching((await model()).entries, new URL(tab.url).origin).map(({ id, title, username }) => ({ id, title, username })) };
  },
  async fillTab({ tabId, id }) {
    const t = await ticket(id, { tabId });
    await chrome.tabs.sendMessage(tabId, { do: 'fill', ticket: t });
  },
};

// ---- Ausfuellen: Einmal-Tickets ----
// Das Passwort wird erst herausgegeben, wenn der Browser selbst (sender.origin) bestaetigt,
// dass der anfragende Frame zur gespeicherten Adresse gehoert.
const token = () => toB64(crypto.getRandomValues(new Uint8Array(18)));
async function ticket(id, where) { const t = token(); await S.set({ [`t:${t}`]: { id, ...where, until: Date.now() + 30000 } }); return t; }
const frameOf = (s) => ({ tabId: s.tab.id, frameId: s.frameId, documentId: s.documentId });

async function siteEntries(origin) { return matching((await model()).entries, origin); }

const page = { // Befehle aus Webseiten (Content-Script) - nichts davon wird vertraut
  async status(_, s) {
    const unlocked = await isUnlocked();
    return { exists: !!(await get(L, 'vault')), unlocked, count: unlocked ? (await siteEntries(s.origin)).length : 0 };
  },
  async openMenu({ kind }, s) {
    const m = token();
    const n = (await isUnlocked()) ? (await siteEntries(s.origin)).length : 0;
    await S.set({ menu: { token: m, ...frameOf(s), origin: s.origin, kind: kind === 'new' ? 'new' : 'login', opened: Date.now() } });
    return { token: m, rows: n };
  },
  async redeem({ ticket: t }, s) {
    const k = `t:${t}`; const x = await get(S, k);
    if (!x || x.until < Date.now() || x.tabId !== s.tab.id || (x.documentId && x.documentId !== s.documentId)) return null;
    if (x.generated) { await S.remove(k); return { password: x.generated, generated: true }; }
    const e = (await model()).entries.find((y) => y.id === x.id && !y.trashed);
    if (!e || !entryScore(e, s.origin)) return null;
    await S.remove(k); await touch();
    return { username: e.username, password: e.password };
  },
  async captured({ username, password }, s) {
    if (typeof password !== 'string' || !password || password.length > 500 || !(await get(L, 'vault'))) return null;
    username = String(username || '').slice(0, 300);
    const p = { username, password, origin: s.origin, site: siteOf(s.origin), at: Date.now() };
    if (await isUnlocked() && !(await classify(p))) return null;
    await S.set({ [`p:${s.tab.id}`]: p });
    return true;
  },
  async pending(_, s) { // nur der oberste Frame zeigt die Speichern-Leiste
    if (s.frameId !== 0) return null;
    const p = await get(S, `p:${s.tab.id}`);
    if (!p || Date.now() - p.at > 180000) return null;
    if (await isUnlocked() && !(await classify(p))) { await S.remove(`p:${s.tab.id}`); return null; }
    const m = token();
    await S.set({ menu: { token: m, ...frameOf(s), kind: 'save' } });
    return { token: m };
  },
};
/** null = nichts zu tun, sonst 'new' oder {update:id} */
async function classify(p) {
  const list = await siteEntries(p.origin);
  if (list.some((e) => e.password === p.password && (!p.username || e.username.toLowerCase() === p.username.toLowerCase()))) return null;
  const never = await serial(async () => (await openVault()).neverSites());
  if (never.includes(p.site)) return null;
  const same = p.username ? list.find((e) => e.username.toLowerCase() === p.username.toLowerCase()) : list.length === 1 ? list[0] : null;
  return same ? { update: same.id } : 'new';
}

async function menuCtx(t) { const m = await get(S, 'menu'); if (!m || m.token !== t) throw new Error('Abgelaufen.'); return m; }
const toFrame = (m, msg) => chrome.tabs.sendMessage(m.tabId, msg, { frameId: m.frameId });

const menu = { // eigene Auswahlliste, eingebettet in die Webseite
  async data({ token: t }) {
    const m = await menuCtx(t); const unlocked = await isUnlocked();
    if (m.kind === 'save') {
      const p = await get(S, `p:${m.tabId}`); if (!p) throw new Error('Abgelaufen.');
      const c = unlocked ? await classify(p) : 'new';
      return { kind: 'save', unlocked, site: p.site, username: p.username, update: !!c?.update, lists: unlocked ? (await model()).lists : [] };
    }
    return { kind: m.kind, unlocked, site: siteOf(m.origin), entries: unlocked ? (await siteEntries(m.origin)).map(({ id, title, username }) => ({ id, title, username })) : [] };
  },
  async pick({ token: t, id }) { const m = await menuCtx(t); await toFrame(m, { do: 'fill', ticket: await ticket(id, m) }); await toFrame(m, { do: 'close' }); },
  async generate({ token: t }) {
    const m = await menuCtx(t); const k = token();
    await S.set({ [`t:${k}`]: { generated: generate(), ...m, until: Date.now() + 30000 } });
    await toFrame(m, { do: 'fill', ticket: k }); await toFrame(m, { do: 'close' });
  },
  async close({ token: t }) { const m = await menuCtx(t); if (m.kind === 'save') await S.remove(`p:${m.tabId}`); await toFrame(m, { do: 'close' }); },
  async unlock({ token: t }) { const m = await menuCtx(t); if (m.kind !== 'save') await toFrame(m, { do: 'close' }); await openPopup(); },
  async manage({ token: t }) { const m = await menuCtx(t); await toFrame(m, { do: 'close' }); await openApp(); },
  async save({ token: t, listId, username }) {
    const m = await menuCtx(t); const p = await get(S, `p:${m.tabId}`); if (!p) throw new Error('Abgelaufen.');
    p.username = String(username ?? p.username);
    const c = await classify(p);
    if (c?.update) await mutate((v) => v.saveEntry({ id: c.update, password: p.password }));
    else if (c) await mutate((v) => v.saveEntry({ listId, title: p.site, url: p.origin, username: p.username, password: p.password }));
    await L.set({ settings: { ...(await settings()), lastList: listId } });
    await menu.close({ token: t });
  },
  async never({ token: t }) { const m = await menuCtx(t); const p = await get(S, `p:${m.tabId}`); await mutate((v) => v.setNever(p.site, true)); await menu.close({ token: t }); },
};
async function openPopup() { try { await chrome.action.openPopup(); } catch { await openApp(); } }
async function openApp() {
  const url = chrome.runtime.getURL('app.html');
  const [t] = await chrome.tabs.query({ url });
  if (t) { await chrome.tabs.update(t.id, { active: true }); await chrome.windows.update(t.windowId, { focused: true }); } else await chrome.tabs.create({ url });
}
app.openApp = openApp;

const OWN = `chrome-extension://${chrome.runtime.id}`;
function apiFor(sender) {
  if (sender.id !== chrome.runtime.id) return null;
  const u = new URL(sender.url || 'about:blank');
  if (sender.origin === OWN || u.origin === OWN || u.protocol === 'chrome-extension:') {
    if (u.pathname === '/menu.html') return menu;
    if ((u.pathname === '/app.html' || u.pathname === '/popup.html') && u.origin === OWN) return app;
    return null;
  }
  return sender.tab && /^https?:\/\//.test(sender.origin || '') ? page : null;
}
chrome.runtime.onMessage.addListener((msg, sender, reply) => {
  if (!msg?.op) return false;
  const api = apiFor(sender);
  if (!api || !Object.hasOwn(api, msg.op)) { reply({ error: 'Nicht erlaubt.' }); return false; }
  (async () => {
    try {
      const value = await api[msg.op](msg, sender);
      if (api === app && await isUnlocked()) await touch();
      reply({ value: value ?? null });
    } catch (e) { reply({ error: e.message || String(e), code: e.code }); }
  })();
  return true;
});
chrome.tabs.onRemoved.addListener((id) => S.remove(`p:${id}`));
chrome.runtime.onInstalled.addListener(({ reason }) => { if (reason === 'install') openApp(); });
