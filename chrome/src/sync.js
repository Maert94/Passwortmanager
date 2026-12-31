// Abgleich im eigenen WLAN: das Handy oeffnet kurz einen Empfaenger, der PC ruft ihn auf.
// Jede Nachricht ist mit AES-256-GCM verschluesselt; der Schluessel stammt aus dem Kopplungscode (80 Bit).
// Der Inhalt selbst ist zusaetzlich der verschluesselte KDBX-Tresor.
import { toB64, fromB64 } from './vault.js';

export const PORT = 47615;
const enc = new TextEncoder(); const dec = new TextDecoder();

export function normalizePairing(s) {
  const c = s.toUpperCase().replace(/[^0-9A-Z]/g, '').replace(/O/g, '0').replace(/[IL]/g, '1');
  if (!/^[0-9A-HJKMNP-TV-Z]{16}$/.test(c)) throw new Error('Der Kopplungscode hat 16 Zeichen, zum Beispiel K7QF-2MXD-9RTA-4HWZ.');
  return c;
}
async function keyFor(code, dir) {
  const k = await crypto.subtle.importKey('raw', enc.encode(code), { name: 'HMAC', hash: 'SHA-256' }, false, ['sign']);
  const raw = await crypto.subtle.sign('HMAC', k, enc.encode(`lpm-sync-v1|${dir}`));
  return crypto.subtle.importKey('raw', raw, 'AES-GCM', false, ['encrypt', 'decrypt']);
}
export async function seal(code, dir, obj) {
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const ct = new Uint8Array(await crypto.subtle.encrypt({ name: 'AES-GCM', iv }, await keyFor(code, dir), enc.encode(JSON.stringify(obj))));
  const out = new Uint8Array(12 + ct.length); out.set(iv); out.set(ct, 12);
  return out;
}
export async function unseal(code, dir, u8) {
  const pt = await crypto.subtle.decrypt({ name: 'AES-GCM', iv: u8.slice(0, 12) }, await keyFor(code, dir), u8.slice(12));
  return JSON.parse(dec.decode(pt));
}

export class PhoneClient {
  constructor(address, pairing) {
    const m = /^(?:http:\/\/)?(\d{1,3}(?:\.\d{1,3}){3})(?::(\d+))?\/?$/.exec(address.trim());
    if (!m) throw new Error('Bitte die Adresse so eingeben, wie das Handy sie anzeigt, zum Beispiel 192.168.1.23.');
    this.url = `http://${m[1]}:${m[2] || PORT}/sync`;
    this.code = normalizePairing(pairing); this.ctr = 0; this.sid = null;
  }
  async call(msg) {
    const nonce = toB64(crypto.getRandomValues(new Uint8Array(12)));
    let res;
    try {
      res = await fetch(this.url, { method: 'POST', body: await seal(this.code, 'c2s', { ...msg, nonce, sid: this.sid, ctr: ++this.ctr }), signal: AbortSignal.timeout(30000), cache: 'no-store', credentials: 'omit' });
    } catch { throw new Error('Das Handy ist nicht erreichbar. Sind beide Geräte im selben WLAN und ist auf dem Handy "Abgleich" geöffnet?'); }
    if (res.status === 403) throw new Error('Der Kopplungscode stimmt nicht.');
    if (!res.ok) throw new Error(`Das Handy meldet einen Fehler (${res.status}).`);
    let r;
    try { r = await unseal(this.code, 's2c', new Uint8Array(await res.arrayBuffer())); } catch { throw new Error('Die Antwort konnte nicht geprüft werden. Bitte den Kopplungscode kontrollieren.'); }
    if (r.nonce !== nonce) throw new Error('Die Antwort passt nicht zur Anfrage.');
    if (r.error) throw Object.assign(new Error(r.message || r.error), { code: r.error });
    return r;
  }
  async hello() { const r = await this.call({ op: 'hello' }); this.sid = r.sid; return r; }
  async get() { const r = await this.call({ op: 'get' }); return { vault: r.vault ? fromB64(r.vault) : null, rev: r.rev }; }
  put(bytes, baseRev) { return this.call({ op: 'put', vault: toB64(bytes), baseRev }); }
}
