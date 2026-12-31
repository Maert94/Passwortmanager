// Tresor-Kern: liest/schreibt eine Standard-KDBX4-Datei (KeePass-Format).
// Laeuft unveraendert im Service Worker und in Node (Tests).
import kdbxweb from 'kdbxweb';
import { argon2id, argon2d } from 'hash-wasm';
import { normalizeUrl } from './match.js';

const { Kdbx, Credentials, ProtectedValue, Consts, KdbxUuid, KdbxGroup, Int64, VarDictionary, KdbxError } = kdbxweb;

kdbxweb.CryptoEngine.setArgon2Impl(async (password, salt, memorySize, iterations, hashLength, parallelism, type) => {
  const fn = type === 2 ? argon2id : argon2d;
  const out = await fn({
    password: new Uint8Array(password), salt: new Uint8Array(salt),
    memorySize, iterations, hashLength, parallelism, outputType: 'binary',
  });
  return out.buffer.slice(out.byteOffset, out.byteOffset + out.byteLength);
});

export const KDF = { iterations: 3, memory: 64 * 1024 * 1024, parallelism: 1 };
export const DEFAULT_LISTS = ['Privat', 'Geschäftlich'];
const TRASH = 'Papierkorb';
const EXTRA_URL = /^KP2A_URL(_\d+)?$/;
const NEVER = 'lpm.never'; const NAS = 'lpm.nas'; const PIN = 'lpm.pin';

export class WrongCodeError extends Error { constructor() { super('Der Code ist falsch.'); this.code = 'WRONG_CODE'; } }
export class DamagedError extends Error { constructor(m) { super(m || 'Die Tresor-Datei ist beschädigt oder kein KDBX-Tresor.'); this.code = 'DAMAGED'; } }

const text = (v) => (v == null ? '' : typeof v === 'string' ? v : v.getText());

export function codeProblem(code) {
  if (code.length < 10) return 'Der Code braucht mindestens 10 Zeichen.';
  if (new Set(code).size < 5) return 'Der Code besteht aus zu wenigen verschiedenen Zeichen.';
  const seq = '01234567890123456789 abcdefghijklmnopqrstuvwxyz qwertzuiop';
  if (seq.includes(code.toLowerCase()) || /^(passwor[td]|qwert)/i.test(code)) return 'Der Code ist zu leicht zu erraten.';
  return null;
}

export function pinProblem(pin) {
  if (!/^\d{4}$/.test(pin)) return 'Der Zahlencode braucht genau 4 Zahlen.';
  if (/^(\d)\1{3}$/.test(pin) || '0123456789'.includes(pin) || '9876543210'.includes(pin)) return 'Dieser Zahlencode ist zu leicht zu erraten.';
  return null;
}
async function pinHash(pin, salt) {
  const k = await crypto.subtle.importKey('raw', new TextEncoder().encode(pin), 'PBKDF2', false, ['deriveBits']);
  return toB64(new Uint8Array(await crypto.subtle.deriveBits({ name: 'PBKDF2', hash: 'SHA-256', salt, iterations: 200000 }, k, 256)));
}

export const credentialsFor = async (code) => {
  const c = new Credentials(ProtectedValue.fromString(code.normalize('NFC')));
  await c.ready;
  return c;
};
export const credentialsToHash = (c) => kdbxweb.ByteUtils.bytesToBase64(c.passwordHash.getBinary());
export const credentialsFromHash = async (b64) => {
  const c = new Credentials(null);
  await c.ready;
  c.passwordHash = ProtectedValue.fromBinary(kdbxweb.ByteUtils.base64ToBytes(b64).buffer);
  return c;
};

export class Vault {
  constructor(db) { this.db = db; }

  static async create(code) {
    const db = Kdbx.create(await credentialsFor(code), 'Passwörter');
    db.setKdf(Consts.KdfId.Argon2id);
    const { ValueType } = VarDictionary;
    const p = db.header.kdfParameters;
    p.set('I', ValueType.UInt64, Int64.from(KDF.iterations));
    p.set('M', ValueType.UInt64, Int64.from(KDF.memory));
    p.set('P', ValueType.UInt32, KDF.parallelism);
    db.createRecycleBin();
    db.getGroup(db.meta.recycleBinUuid).name = TRASH;
    for (const name of DEFAULT_LISTS) db.createGroup(db.getDefaultGroup(), name);
    return new Vault(db);
  }

  static async open(bytes, credentials) {
    try {
      return new Vault(await Kdbx.load(toArrayBuffer(bytes), credentials));
    } catch (e) {
      if (e instanceof KdbxError && e.code === Consts.ErrorCodes.InvalidKey) throw new WrongCodeError();
      throw new DamagedError();
    }
  }

  async save() { return new Uint8Array(await this.db.save()); }
  get credentials() { return this.db.credentials; }
  async setCode(code) { await this.db.credentials.setPassword(ProtectedValue.fromString(code.normalize('NFC'))); this.db.meta.keyChanged = new Date(); }

  // ---- Lesen ----
  get root() { return this.db.getDefaultGroup(); }
  get trash() { const u = this.db.meta.recycleBinUuid; return u ? this.db.getGroup(u) : undefined; }

  groups() { // alle Listen mit Pfadnamen, ohne Wurzel und Papierkorb
    const out = []; const trash = this.trash;
    const walk = (g, path) => {
      if (g === trash) return;
      const p = path ? `${path} / ${g.name}` : g.name || '';
      out.push({ g, name: p });
      g.groups.forEach((c) => walk(c, p));
    };
    this.root.groups.forEach((g) => walk(g, ''));
    return out;
  }

  model() {
    const trash = this.trash;
    const lists = this.groups().map(({ g, name }) => ({ id: g.uuid.id, name }));
    const entries = [];
    const add = (g, listId, trashed) => g.entries.forEach((e) => entries.push(this.#toPlain(e, listId, trashed)));
    if (this.root.entries.length) { lists.unshift({ id: this.root.uuid.id, name: 'Ohne Liste' }); add(this.root, this.root.uuid.id, false); }
    this.groups().forEach(({ g }) => add(g, g.uuid.id, false));
    if (trash) for (const g of trash.allGroups()) add(g, null, true);
    return { lists, entries };
  }

  #toPlain(e, listId, trashed) {
    const f = e.fields;
    const url = text(f.get('URL'));
    const extra = [...f.keys()].filter((k) => EXTRA_URL.test(k)).map((k) => text(f.get(k))).filter(Boolean);
    return {
      id: e.uuid.id, listId, trashed,
      title: text(f.get('Title')), username: text(f.get('UserName')), password: text(f.get('Password')),
      url, extraUrls: extra, notes: text(f.get('Notes')),
      modified: e.lastModTime, historyCount: e.history.length,
    };
  }

  #entry(id) {
    for (const e of this.root.allEntries()) if (e.uuid.id === id) return e;
    throw new Error('Eintrag nicht gefunden.');
  }
  #group(id) {
    const g = this.db.getGroup(id);
    if (!g) throw new Error('Liste nicht gefunden.');
    return g;
  }

  // ---- Eintraege ----
  saveEntry(data) {
    let e;
    if (data.id) {
      e = this.#entry(data.id);
      e.pushHistory();
      if (data.listId && e.parentGroup.uuid.id !== data.listId) this.db.move(e, this.#group(data.listId));
    } else {
      e = this.db.createEntry(this.#group(data.listId));
    }
    const set = (k, v) => { if (v !== undefined) e.fields.set(k, v); };
    set('Title', data.title); set('UserName', data.username); set('URL', data.url); set('Notes', data.notes);
    if (data.password !== undefined) e.fields.set('Password', ProtectedValue.fromString(data.password));
    if (data.extraUrls) {
      [...e.fields.keys()].filter((k) => EXTRA_URL.test(k)).forEach((k) => e.fields.delete(k));
      data.extraUrls.filter(Boolean).forEach((u, i) => e.fields.set(i ? `KP2A_URL_${i}` : 'KP2A_URL', u));
    }
    e.times.update();
    return e.uuid.id;
  }
  history(id) {
    return this.#entry(id).history.map((h) => ({ modified: h.lastModTime, password: text(h.fields.get('Password')), username: text(h.fields.get('UserName')) })).reverse();
  }
  moveEntries(ids, listId) { const g = this.#group(listId); ids.forEach((id) => this.db.move(this.#entry(id), g)); }
  trashEntries(ids) { ids.forEach((id) => this.db.remove(this.#entry(id))); }
  destroyEntries(ids) {
    const inTrash = new Set(this.trash ? [...this.trash.allEntries()].map((e) => e.uuid.id) : []);
    ids.filter((id) => inTrash.has(id)).forEach((id) => this.db.move(this.#entry(id), null));
  }

  // ---- Listen ----
  addList(name) {
    name = name.trim();
    if (!name) throw new Error('Bitte einen Namen eingeben.');
    if (this.groups().some((x) => x.name.toLowerCase() === name.toLowerCase())) throw new Error('Diese Liste gibt es schon.');
    return this.db.createGroup(this.root, name).uuid.id;
  }
  renameList(id, name) {
    if (!name.trim()) throw new Error('Bitte einen Namen eingeben.');
    const g = this.#group(id); g.name = name.trim(); g.times.update();
  }
  removeList(id) { // Eintraege wandern in den Papierkorb
    const g = this.#group(id);
    if (g === this.root || g === this.trash) throw new Error('Diese Liste kann nicht gelöscht werden.');
    [...g.allEntries()].forEach((e) => this.db.remove(e));
    this.db.move(g, null);
  }

  // ---- "Nie speichern" ----
  neverSites() { try { return JSON.parse(this.db.meta.customData.get(NEVER)?.value || '[]'); } catch { return []; } }
  setNever(site, on) {
    const s = new Set(this.neverSites()); if (on) s.add(site); else s.delete(site);
    this.db.meta.customData.set(NEVER, { value: JSON.stringify([...s].sort()), lastModified: new Date() });
  }

  // ---- Import / Abgleich ----
  importRows(rows, listId) {
    const key = (u, n, p) => JSON.stringify([normalizeUrl(u), n, p]);
    const seen = new Set(this.model().entries.filter((e) => !e.trashed).map((e) => key(e.url, e.username, e.password)));
    let added = 0; let skipped = 0;
    for (const r of rows) {
      const k = key(r.url, r.username, r.password);
      if (seen.has(k)) { skipped++; continue; }
      seen.add(k); added++;
      this.saveEntry({ ...r, listId });
    }
    return { added, skipped };
  }

  /** Fuehrt einen anderen Stand in diesen Tresor zusammen. */
  merge(other) {
    const nas = [this.nas(), other.nas()].filter(Boolean).sort((x, y) => y.at - x.at)[0];
    const pin = [this.pin(), other.pin()].filter(Boolean).sort((x, y) => y.at - x.at)[0];
    const never = [...new Set([...this.neverSites(), ...other.neverSites()])];
    const same = this.root.uuid.id === other.root.uuid.id;
    if (same) { rescue(this, other); rescue(other, this); this.db.merge(other.db); } else this.#importFrom(other);
    if (nas) this.#setJson(NAS, nas);
    if (pin) this.#setJson(PIN, pin);
    if (never.length) this.#setJson(NEVER, never.sort());
    return same ? 'merged' : 'imported';
  }
  #importFrom(other) { // zwei unabhaengig angelegte Tresore: Listen nach Namen zusammenfuehren
    const ids = new Map(this.groups().map((x) => [x.name.toLowerCase(), x.g.uuid.id]));
    const m = other.model();
    for (const l of m.lists) {
      const id = ids.get(l.name.toLowerCase()) || this.addList(l.name);
      this.importRows(m.entries.filter((e) => e.listId === l.id && !e.trashed).map(({ id: _, ...e }) => e), id);
    }
  }
  #setJson(k, v) { this.db.meta.customData.set(k, { value: JSON.stringify(v), lastModified: new Date() }); }

  // ---- NAS-Zugang: liegt mit im verschluesselten Tresor, damit jedes Geraet ihn kennt ----
  nas() { try { return JSON.parse(this.db.meta.customData.get(NAS)?.value || 'null'); } catch { return null; } }
  setNas(cfg) { if (cfg) this.#setJson(NAS, { ...cfg, at: Date.now() }); else this.db.meta.customData.delete(NAS); }

  // ---- Zahlencode des Handys: nur als Pruefwert im verschluesselten Tresor. Den Tresor selbst oeffnet er nie. ----
  pin() { try { return JSON.parse(this.db.meta.customData.get(PIN)?.value || 'null'); } catch { return null; } }
  async setPin(pin) {
    const bad = pinProblem(pin); if (bad) throw new Error(bad);
    const salt = crypto.getRandomValues(new Uint8Array(16));
    this.#setJson(PIN, { salt: toB64(salt), hash: await pinHash(pin, salt), at: Math.max(Date.now(), (this.pin()?.at || 0) + 1) });
  }

  /** Kennung des Inhalts: gleich = nichts abzugleichen. */
  digest() {
    const s = (t) => Math.floor((t || 0) / 1000); const out = [`n|${this.nas()?.at || 0}`, `p|${this.pin()?.at || 0}`];
    const walk = (g) => { out.push(`g|${g.uuid.id}|${g.parentGroup?.uuid.id}|${s(g.locationChanged)}|${s(g.lastModTime)}|${g.name}`); g.entries.forEach((e) => out.push(`e|${e.uuid.id}|${g.uuid.id}|${s(e.locationChanged)}|${s(e.lastModTime)}`)); g.groups.forEach(walk); };
    walk(this.root); for (const d of this.db.deletedObjects) out.push(`d|${d.uuid?.id}`);
    return [...new Set(out)].sort().join('\n');
  }
}

// Wurde eine Liste auf dem anderen Geraet geloescht, waehrend hier darin gearbeitet wurde, bleiben die Eintraege erhalten.
function rescue(a, b) {
  const gone = new Set(b.db.deletedObjects.map((d) => d.uuid?.id));
  const target = a.groups().find((x) => !gone.has(x.g.uuid.id))?.g || a.root;
  for (const { g } of a.groups()) if (gone.has(g.uuid.id)) for (const e of [...g.entries]) if (!gone.has(e.uuid.id)) a.db.move(e, target);
}

export function toArrayBuffer(u8) {
  if (u8 instanceof ArrayBuffer) return u8;
  return u8.buffer.slice(u8.byteOffset, u8.byteOffset + u8.byteLength);
}
export const toB64 = (u8) => kdbxweb.ByteUtils.bytesToBase64(u8);
export const fromB64 = (s) => kdbxweb.ByteUtils.base64ToBytes(s);
