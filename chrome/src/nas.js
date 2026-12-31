// Ablage auf der eigenen NAS ueber WebDAV. Dort liegt nur die verschluesselte KDBX-Datei.
import { toArrayBuffer } from './vault.js';
export const FILE = 'Passwoerter.kdbx';
const err = (m, code) => Object.assign(new Error(m), { code });

const privateHost = (h) => /^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.|100\.(6[4-9]|[7-9]\d|1[01]\d|12[0-7])\.|127\.|169\.254\.)[\d.]+$/.test(h) || /\.(local|lan|home|internal|fritz\.box)$/i.test(h) || !h.includes('.');

/** Moegliche Adressen, verschluesselt zuerst. Unverschluesselt nur im eigenen Netz. */
export function candidates(address) {
  const s = address.trim().replace(/\/+$/, '');
  const m = /^(https?:\/\/)?([a-z0-9.-]+)(?::(\d{1,5}))?$/i.exec(s);
  if (!m) throw err('Bitte nur Name oder Adresse der NAS eingeben, zum Beispiel 192.168.1.10.');
  const [, scheme, host, port] = m; const out = [];
  if (scheme !== 'http://') out.push(`https://${host}:${port || 5006}`);
  if (scheme !== 'https://' && privateHost(host)) out.push(`http://${host}:${port || 5005}`);
  if (!out.length) throw err('Ausserhalb des Heimnetzes geht es nur verschlüsselt mit https://.');
  return out;
}
const utf8B64 = (s) => btoa(String.fromCharCode(...new TextEncoder().encode(s)));

export class Nas {
  constructor(base, cfg) {
    const dir = cfg.folder.split('/').map((x) => x.trim()).filter((x) => x && x !== '..' && x !== '.').map(encodeURIComponent).join('/');
    if (!dir) throw err('Bitte den gemeinsamen Ordner auf der NAS angeben.');
    this.base = base; this.url = `${base}/${dir}/${FILE}`; this.auth = `Basic ${utf8B64(`${cfg.user}:${cfg.password}`)}`;
  }
  async req(method, headers = {}, body) {
    let r;
    try { r = await fetch(this.url, { method, headers: { Authorization: this.auth, ...headers }, body, cache: 'no-store', credentials: 'omit', redirect: 'error', signal: AbortSignal.timeout(method === 'PUT' ? 30000 : 8000) }); } catch { throw err('Die NAS ist gerade nicht erreichbar.', 'OFFLINE'); }
    if (r.status === 401) throw err('Die NAS lehnt Benutzername oder Passwort ab.', 'AUTH');
    if (r.status === 403) throw err('Der NAS-Benutzer darf in diesem Ordner nicht lesen und schreiben.', 'AUTH');
    if (r.status === 507) throw err('Auf der NAS ist kein Platz mehr.', 'NAS');
    return r;
  }
  async get(etag) {
    const r = await this.req('GET', etag ? { 'If-None-Match': etag } : {});
    if (r.status === 304 || r.status === 404) return { status: r.status };
    if (r.status !== 200) throw err(`Die NAS meldet einen Fehler (${r.status}).`, 'NAS');
    return { status: 200, etag: r.headers.get('ETag'), bytes: new Uint8Array(await r.arrayBuffer()) };
  }
  /** false = inzwischen hat ein anderes Geraet geschrieben */
  async put(bytes, etag, isNew) {
    const h = { 'Content-Type': 'application/octet-stream' };
    if (isNew) h['If-None-Match'] = '*'; else if (etag && !etag.startsWith('W/')) h['If-Match'] = etag;
    const r = await this.req('PUT', h, toArrayBuffer(bytes));
    if (r.status === 412 || r.status === 423) return false;
    if (r.status === 409 || r.status === 404 || r.status === 405) throw err('Diesen Ordner gibt es auf der NAS nicht, oder er ist nicht für WebDAV freigegeben.', 'NAS');
    if (!r.ok) throw err(`Die NAS konnte die Datei nicht speichern (${r.status}).`, 'NAS');
    return true;
  }
}
/** Erste Adresse, die antwortet. */
export async function connect(cfg) {
  let last;
  for (const base of candidates(cfg.address)) { const nas = new Nas(base, cfg); try { return { nas, first: await nas.get(null) }; } catch (e) { last = e; if (e.code !== 'OFFLINE') throw e; } }
  throw err('Unter dieser Adresse antwortet kein WebDAV-Dienst. Ist auf der Synology der „WebDAV Server“ installiert und eingeschaltet?', last?.code);
}
