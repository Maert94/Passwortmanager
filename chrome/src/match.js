// Entscheidet, ob ein gespeicherter Eintrag zu einer Webseite gehoert.
import { parse } from 'tldts';

const PSL = { allowPrivateDomains: true };

export function toUrl(s) {
  s = (s || '').trim();
  if (!s) return null;
  try {
    const u = new URL(/^[a-z][a-z0-9+.-]*:\/\//i.test(s) ? s : `https://${s}`);
    return u.protocol === 'http:' || u.protocol === 'https:' ? u : null;
  } catch { return null; }
}
export const normalizeUrl = (s) => { const u = toUrl(s); return u ? u.host.replace(/^www\./, '') : (s || '').trim(); };

/** Registrierbare Domain ("login.firma.co.uk" -> "firma.co.uk"); bei IP/localhost der Host selbst. */
export function siteOf(s) {
  const u = toUrl(s); if (!u) return null;
  const r = parse(u.hostname, PSL);
  return r.isIp || !r.domain ? u.hostname : r.domain;
}

/** 0 = passt nicht, hoeher = besser. */
export function matchScore(entryUrl, pageOrigin) {
  const e = toUrl(entryUrl); const p = toUrl(pageOrigin);
  if (!e || !p) return 0;
  // Nie ein Passwort, das zu einer https-Seite gehoert, auf einer unverschluesselten Seite anbieten.
  if (p.protocol === 'http:' && e.protocol !== 'http:') return 0;
  if (e.hostname === p.hostname) return e.port === p.port ? 4 : 3;
  const a = parse(e.hostname, PSL); const b = parse(p.hostname, PSL);
  if (a.isIp || b.isIp || !a.domain || a.domain !== b.domain) return 0;
  return e.hostname.replace(/^www\./, '') === p.hostname.replace(/^www\./, '') ? 3 : 1;
}
export const entryScore = (e, origin) => Math.max(0, ...[e.url, ...(e.extraUrls || [])].map((u) => matchScore(u, origin)));
export const matching = (entries, origin) => entries
  .filter((e) => !e.trashed).map((e) => [entryScore(e, origin), e]).filter(([s]) => s > 0)
  .sort((x, y) => y[0] - x[0] || y[1].modified - x[1].modified).map(([, e]) => e);
