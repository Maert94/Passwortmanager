// Import der Export-Datei des Google Passwortmanagers (und aehnlicher CSV-Dateien).
export function parseCsv(s) {
  s = s.replace(/^\uFEFF/, '');
  const head = s.slice(0, s.search(/\r?\n|$/));
  const sep = !head.includes(',') && head.includes(';') ? ';' : ',';
  const rows = []; let row = []; let cell = ''; let q = false;
  for (let i = 0; i < s.length; i++) {
    const c = s[i];
    if (q) { if (c === '"') { if (s[i + 1] === '"') { cell += '"'; i++; } else q = false; } else cell += c; }
    else if (c === '"' && cell === '') q = true;
    else if (c === sep) { row.push(cell); cell = ''; }
    else if (c === '\n' || c === '\r') { if (c === '\r' && s[i + 1] === '\n') i++; row.push(cell); rows.push(row); row = []; cell = ''; }
    else cell += c;
  }
  if (cell || row.length) { row.push(cell); rows.push(row); }
  return rows.filter((r) => r.some((x) => x !== ''));
}
const COLS = { title: ['name', 'title', 'titel'], url: ['url', 'website', 'login_uri'], username: ['username', 'user name', 'login_username', 'benutzername'], password: ['password', 'login_password', 'passwort'], notes: ['note', 'notes', 'notizen'] };

export function rowsFromCsv(s) {
  const [head, ...rows] = parseCsv(s);
  const h = (head || []).map((x) => x.trim().toLowerCase());
  const ix = Object.fromEntries(Object.entries(COLS).map(([k, names]) => [k, h.findIndex((x) => names.includes(x))]));
  if (ix.password < 0 || (ix.url < 0 && ix.title < 0)) throw new Error('Diese Datei sieht nicht nach einem Passwort-Export aus. Erwartet werden Spalten wie name, url, username, password.');
  return rows.map((r) => {
    const g = (k) => (ix[k] >= 0 ? r[ix[k]] || '' : '');
    let url = g('url');
    const app = /^android:\/\/[^@]*@([\w.]+)\/?$/.exec(url); // so exportiert Google App-Logins
    if (app) url = `androidapp://${app[1]}`;
    return { title: g('title') || url, url, username: g('username'), password: g('password'), notes: g('notes') };
  }).filter((r) => r.password || r.username);
}
