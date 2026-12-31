// Prueft die echte Erweiterung in Chrome. Start: node test/e2e.mjs
import { createRequire } from 'node:module'; import assert from 'node:assert/strict'; import fs from 'node:fs'; import os from 'node:os'; import http from 'node:http';
import { Vault, credentialsFor } from '../src/vault.js'; import { seal, unseal } from '../src/sync.js';
const { chromium } = createRequire(import.meta.url)(process.env.PLAYWRIGHT || 'playwright');
const CODE = 'Grüner-Apfel-77'; const ID = fs.readFileSync('extension-id.txt', 'utf8').trim(); const shots = process.env.SHOTS;
const LOGIN = '<h1>Shop</h1><form method=post action=/ok><input name=user type=text placeholder=Benutzername><br><br><input name=pw type=password><button>Anmelden</button></form>';
const pages = {
  'https://www.shop.example/': LOGIN, 'https://www.shop.example/ok': '<h1>Willkommen</h1>', 'https://boese.example/': LOGIN, 'http://www.shop.example/': LOGIN,
  'https://neu.example/': '<form><input type=email name=email><br><br><input type=password autocomplete=new-password><input type=password autocomplete=new-password><button>Los</button></form>',
};
const ctx = await chromium.launchPersistentContext(fs.mkdtempSync(`${os.tmpdir()}/lpm-`), { channel: 'chromium', headless: true, viewport: { width: 1180, height: 760 }, colorScheme: 'light', args: ['--no-proxy-server', '--host-resolver-rules=MAP *.example 127.0.0.1:9', '--disable-extensions-except=dist', '--load-extension=dist'], locale: 'de-CH' });
await ctx.route(/^https?:\/\/[\w.]+\.example\//, (r) => { const b = pages[r.request().url()]; return r.fulfill({ status: b ? 200 : 404, contentType: 'text/html; charset=utf-8', headers: { 'content-security-policy': "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'" }, body: b || '' }); });
const step = async (n, f) => { try { await f(); console.log('ok  ', n); step.first = true; } catch (e) { console.log('FAIL', n, '\n', e.message.slice(0, 900)); process.exitCode = 1; if (!step.first) { await ctx.close(); process.exit(1); } if (shots) for (const [i, p] of ctx.pages().entries()) await p.screenshot({ path: `${shots}/fail${i}.png` }).catch(() => {}); } };
const shot = (p, n) => shots && p.screenshot({ path: `${shots}/${n}.png` });
const app = await ctx.newPage(); app.setDefaultTimeout(8000); app.on('console', (m) => m.type() === 'error' && console.log('  konsole:', m.text())); app.on('pageerror', (e) => console.log('  fehler:', e.message));
const send = (o) => app.evaluate((x) => chrome.runtime.sendMessage(x), o); const val = async (o) => { const r = await send(o); if (r.error) throw new Error(r.error); return r.value; };
const menuOf = async (p, ms = 4000) => { for (let i = 0; i < ms / 100; i++) { const f = p.frames().find((x) => /menu\.html/.test(x.url())); if (f && await f.locator('body.ready').count().catch(() => 0)) { await p.waitForTimeout(350); return f; } await p.waitForTimeout(100); } return p.frames().find((x) => /menu\.html/.test(x.url())) || null; };
const open = async (u, sel = 'input[type=password]') => { const p = await ctx.newPage(); p.setDefaultTimeout(8000); await p.goto(u); await p.waitForTimeout(300); if (sel) await p.click(sel); return p; };
const btn = (p, name) => p.getByRole('button', { name, exact: false }).first();

await step('Einrichten, schwacher Code wird abgelehnt', async () => {
  await app.goto(`chrome-extension://${ID}/app.html`); const i = app.locator('.gate input');
  await i.nth(0).fill('1234'); await i.nth(1).fill('1234'); await btn(app, 'Tresor anlegen').click(); await app.getByText('mindestens 10 Zeichen').last().waitFor();
  await i.nth(0).fill(CODE); await i.nth(1).fill(CODE); await btn(app, 'Tresor anlegen').click(); await app.locator('aside').waitFor();
});
await step('Eintrag in Liste Geschäftlich anlegen', async () => {
  await app.locator('.nav', { hasText: 'Geschäftlich' }).click(); await app.locator('.bar button').click(); const d = app.locator('dialog');
  await d.getByLabel('Titel').fill('Shop'); await d.getByLabel('Adresse', { exact: true }).fill('https://shop.example/login'); await d.getByLabel('Benutzername').fill('maxi'); await d.locator('input[type=password]').fill('geheim-1'); await d.getByRole('button', { name: 'Speichern' }).click();
  await app.locator('.detail h2', { hasText: 'Shop' }).waitFor(); assert.ok(!/null|undefined/.test(await app.locator('body').innerText())); await shot(app, 'app');
  assert.ok(!JSON.stringify(await app.evaluate(() => chrome.storage.local.get())).includes('geheim'));
});
await step('Auswahl neben dem Feld, Klick trägt ein', async () => {
  const p = await open('https://www.shop.example/'); const f = await menuOf(p); assert.ok(f, 'Menü'); await shot(p, 'menu');
  await f.locator('.row', { hasText: 'maxi' }).click(); await p.waitForFunction(() => document.querySelector('[type=password]').value); assert.deepEqual(await p.evaluate(() => [...document.querySelectorAll('input')].map((x) => x.value)), ['maxi', 'geheim-1']); await p.close();
});
await step('Fremde Seite bekommt nichts angeboten', async () => { const p = await open('https://boese.example/'); const f = await menuOf(p); assert.ok(f); await f.getByText('nichts gespeichert').waitFor(); assert.equal(await f.getByText('maxi').count(), 0); await p.close(); });
await step('Unverschlüsselte http-Seite bekommt nichts', async () => { const p = await open('http://www.shop.example/'); const f = await menuOf(p); assert.ok(f); assert.equal(await f.getByText('maxi').count(), 0); await p.close(); });
for (const [n, css] of [['durchsichtig', 'opacity:.01'], ['überdeckt', null]]) await step(`Unsichtbar gemachte Auswahl nimmt keinen Klick an (${n})`, async () => {
  const p = await open('https://www.shop.example/', null);
  await p.evaluate((c) => new MutationObserver((ms) => ms.forEach((m) => m.addedNodes.forEach((x) => { if (x.popover !== 'manual' || x.dataset.x) return; if (c) x.style.cssText += `;${c}!important`; else { const d = document.createElement('div'); d.dataset.x = 1; d.popover = 'manual'; d.style.cssText = 'position:fixed;inset:0;margin:0;width:100vw;height:100vh;border:0;background:#fff;pointer-events:none'; document.body.append(d); setTimeout(() => d.showPopover(), 50); } }))).observe(document.documentElement, { childList: true, subtree: true }), css);
  await p.click('[type=password]'); await p.waitForTimeout(1300);
  const f = p.frames().find((x) => /menu/.test(x.url())); assert.ok(f, 'Menü da'); const b = await f.locator('.row', { hasText: 'maxi' }).boundingBox();
  await p.mouse.click(b.x + 40, b.y + 20); await p.waitForTimeout(500); assert.equal(await p.inputValue('[type=password]'), ''); await f.getByText('Zur Sicherheit blockiert').waitFor(); await p.close();
});
await step('Neues Login wird erkannt und gespeichert', async () => {
  const p = await open('https://www.shop.example/', '[name=user]'); await p.keyboard.type('anna'); await p.fill('[type=password]', 'neu-55'); await p.click('button'); await p.getByText('Willkommen').waitFor();
  const f = await menuOf(p); assert.ok(f, 'Leiste'); await f.getByText('Login speichern?').waitFor(); await shot(p, 'speichern'); await f.getByLabel('Liste').selectOption({ label: 'Privat' }); await f.getByRole('button', { name: 'Speichern' }).click(); await p.waitForTimeout(1200);
  const m = (await val({ op: 'state' })).model; const e = m.entries.find((x) => x.username === 'anna'); assert.equal(e.password, 'neu-55'); assert.equal(m.lists.find((l) => l.id === e.listId).name, 'Privat'); await p.close();
});
await step('Geändertes Passwort wird aktualisiert', async () => {
  const p = await open('https://www.shop.example/', '[name=user]'); await p.keyboard.type('anna'); await p.fill('[type=password]', 'neu-66'); await p.press('[type=password]', 'Enter'); await p.getByText('Willkommen').waitFor(); const f = await menuOf(p); await f.getByText('Passwort aktualisieren?').waitFor(); await f.getByRole('button', { name: 'Aktualisieren' }).click(); await p.waitForTimeout(1200);
  const a = (await val({ op: 'state' })).model.entries.filter((x) => x.username === 'anna'); assert.equal(a.length, 1); assert.equal(a[0].password, 'neu-66'); assert.equal(a[0].historyCount, 1); await p.close();
});
await step('Passwort erzeugen bei Registrierung, beide Felder', async () => { const p = await open('https://neu.example/'); const f = await menuOf(p); await f.getByText('erzeugen').click(); await p.waitForTimeout(500); const v = await p.evaluate(() => [...document.querySelectorAll('[type=password]')].map((x) => x.value)); assert.equal(v[0].length, 20); assert.equal(v[0], v[1]); await p.close(); });
await step('Import aus Google-CSV über die Oberfläche', async () => {
  await app.reload(); await btn(app, 'Einstellungen').click(); await btn(app, 'Code ändern').waitFor(); await shot(app, 'einst'); assert.ok(!/null|undefined/.test(await app.locator('body').innerText())); await btn(app, 'Aus Google importieren').click(); await app.locator('dialog input[type=file]').setInputFiles({ name: 'g.csv', mimeType: 'text/csv', buffer: Buffer.from('name,url,username,password,note\nBank,https://bank.example,m,"x,1",\nSBB,android://a==@ch.sbb.mobile/,m,y,\n') }); await btn(app.locator('dialog'), 'Importieren').click(); await app.getByText('2 Passwörter übernommen').waitFor(); await btn(app, 'Verstanden').click(); await shot(app, 'app2');
});
await step('Webseite kann keine App-Befehle senden', async () => { const p = await open('https://www.shop.example/', null); assert.equal(await p.evaluate(() => typeof chrome === 'undefined' || !chrome.runtime?.sendMessage), true); assert.equal(p.frames().length, 1); await p.close(); });
await step('Abgleich mit (nachgebildetem) Handy im WLAN', async () => {
  const PAIR = 'K7QF2MXD9RTA4HWZ'; let phone = null; let sent = 0;
  const srv = http.createServer((q, r) => { const c = []; q.on('data', (x) => c.push(x)); q.on('end', async () => { let m; try { m = await unseal(PAIR, 'c2s', new Uint8Array(Buffer.concat(c))); } catch { r.writeHead(403).end(); return; } const a = { nonce: m.nonce }; if (m.op === 'hello') Object.assign(a, { sid: 's', hasVault: !!phone, rev: 1 }); if (m.op === 'get') Object.assign(a, { vault: phone, rev: 1 }); if (m.op === 'put') { phone = m.vault; sent++; } r.end(await seal(PAIR, 's2c', a)); }); });
  await new Promise((k) => srv.listen(47615, '0.0.0.0', k)); const ip = Object.values(os.networkInterfaces()).flat().find((x) => x.family === 'IPv4' && !x.internal).address;
  const wrong = await send({ op: 'sync', address: ip, pairing: 'AAAA-AAAA-AAAA-AAAA' }); assert.match(wrong.error, /Kopplungscode stimmt nicht/);
  assert.equal((await val({ op: 'sync', address: ip, pairing: 'k7qf-2mxd-9rta-4hwz' })).result, 'sent');
  const h = await Vault.open(new Uint8Array(Buffer.from(phone, 'base64')), await credentialsFor(CODE)); h.saveEntry({ listId: h.model().lists[0].id, title: 'Vom Handy', password: 'h', url: 'https://h.example' }); phone = Buffer.from(await h.save()).toString('base64');
  const r = await val({ op: 'sync', address: ip, pairing: '' }); assert.equal(r.result, 'merged'); assert.equal(r.added, 1); assert.equal(sent, 2);
  assert.ok((await val({ op: 'state' })).model.entries.some((e) => e.title === 'Vom Handy')); srv.close();
});
await step('Symbol-Fenster und Sperren', async () => {
  const q = await ctx.newPage(); await q.setViewportSize({ width: 360, height: 420 }); await q.goto(`chrome-extension://${ID}/popup.html`); await q.getByPlaceholder('Alle Passwörter').fill('shop'); await q.locator('.row').first().waitFor(); await shot(q, 'popup'); await q.close();
  await val({ op: 'lock' }); await app.getByText('Tresor entsperren').waitFor(); assert.equal(await app.evaluate(async () => Object.keys(await chrome.storage.session.get()).filter((k) => k !== 'active').length), 0);
  const p = await open('https://www.shop.example/'); const f = await menuOf(p); await f.getByText('Tresor entsperren').waitFor(); assert.equal(await f.getByText('maxi').count(), 0); await shot(p, 'gesperrt'); await p.close();
  await app.locator('.gate input').fill('falsch-falsch'); await btn(app, 'Entsperren').click(); await app.getByText('Der Code ist falsch').waitFor(); await app.locator('.gate input').fill(CODE); await btn(app, 'Entsperren').click(); await app.locator('aside').waitFor();
});
await step('Code ändern', async () => { await val({ op: 'changeCode', oldCode: CODE, code: 'Neuer-Code-4711' }); await val({ op: 'lock' }); assert.match((await send({ op: 'unlock', code: CODE })).error, /falsch/); await val({ op: 'unlock', code: 'Neuer-Code-4711' }); assert.ok((await val({ op: 'state' })).model.entries.length >= 5); });
await ctx.close(); process.exit();
