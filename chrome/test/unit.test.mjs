import test from 'node:test'; import assert from 'node:assert/strict'; import fs from 'node:fs';
import { Vault, credentialsFor, credentialsToHash, credentialsFromHash, codeProblem, WrongCodeError, DamagedError } from '../src/vault.js';
import { matchScore, matching, siteOf } from '../src/match.js';
import { rowsFromCsv } from '../src/csv.js'; import { generate } from '../src/generator.js';
import { candidates } from '../src/nas.js'; import { seal, unseal, normalizePairing } from '../src/sync.js';
const CODE = 'Grüner-Apfel-77'; const cr = () => credentialsFor(CODE);
const reopen = async (v) => Vault.open(await v.save(), await cr());
const tick = () => new Promise((r) => setTimeout(r, 1100)); // KDBX speichert Zeiten sekundengenau

test('Tresor: anlegen, speichern, falscher Code, Hash-Anmeldung', async () => {
  const v = await Vault.create(CODE);
  const { lists } = v.model();
  assert.deepEqual(lists.map((l) => l.name), ['Privat', 'Geschäftlich']);
  v.saveEntry({ listId: lists[1].id, title: 'Büro', username: 'm@firma.ch', password: 'pä"<&>ss', url: 'https://firma.ch', notes: 'z1\nz2', extraUrls: ['androidapp://ch.firma'] });
  const bytes = await v.save();
  assert.ok(!Buffer.from(bytes).includes('firma'));
  const t = Date.now(); const w = await Vault.open(bytes, await cr()); console.log('Öffnen ms', Date.now() - t);
  const e = w.model().entries[0];
  assert.equal(e.password, 'pä"<&>ss'); assert.equal(e.notes, 'z1\nz2'); assert.deepEqual(e.extraUrls, ['androidapp://ch.firma']); assert.equal(e.listId, lists[1].id);
  await assert.rejects(async () => Vault.open(bytes, await credentialsFor('Falscher-Code-1')), WrongCodeError);
  await assert.rejects(async () => Vault.open(new Uint8Array(50), await cr()), DamagedError);
  await Vault.open(bytes, await credentialsFromHash(credentialsToHash(await cr())));
  await w.setCode('Neuer-Code-1234'); const b2 = await w.save();
  await assert.rejects(async () => Vault.open(b2, await cr()), WrongCodeError);
  await Vault.open(b2, await credentialsFor('Neuer-Code-1234'));
  if (process.env.FIXTURE) fs.writeFileSync(process.env.FIXTURE, bytes);
});
test('Einträge: ändern mit Verlauf, verschieben, Papierkorb, Listen', async () => {
  let v = await Vault.create(CODE); const [p, g] = v.model().lists;
  const id = v.saveEntry({ listId: p.id, title: 'A', username: 'u', password: 'alt', url: 'a.ch' });
  v.saveEntry({ id, password: 'neu' });
  assert.equal(v.history(id)[0].password, 'alt'); assert.equal(v.model().entries[0].title, 'A');
  v.moveEntries([id], g.id); v = await reopen(v); assert.equal(v.model().entries[0].listId, g.id);
  v.destroyEntries([id]); assert.equal(v.model().entries.length, 1, 'nur aus dem Papierkorb endgültig löschbar');
  v.trashEntries([id]); assert.equal(v.model().entries[0].trashed, true);
  v.moveEntries([id], p.id); assert.equal(v.model().entries[0].trashed, false);
  const l = v.addList('Verein'); v.moveEntries([id], l); assert.throws(() => v.addList('verein'));
  v.removeList(l); assert.equal(v.model().entries[0].trashed, true); assert.equal(v.model().lists.length, 2);
  v.destroyEntries([id]); v = await reopen(v); assert.equal(v.model().entries.length, 0);
});
test('Abgleich: beide Seiten geändert, gelöscht, verschoben', async () => {
  const a = await Vault.create(CODE); const [p, g] = a.model().lists;
  const x = a.saveEntry({ listId: p.id, title: 'X', password: '1' }); const y = a.saveEntry({ listId: p.id, title: 'Y', password: '1' }); const z = a.saveEntry({ listId: p.id, title: 'Z', password: '1' });
  const b = await reopen(a); await tick();
  a.saveEntry({ id: x, password: 'vomPC' }); b.saveEntry({ id: y, password: 'vomHandy' }); b.moveEntries([z], g.id); b.saveEntry({ listId: g.id, title: 'Neu', password: 'n' });
  const a2 = await reopen(a); assert.equal(a2.merge(await reopen(b)), 'merged');
  const m = Object.fromEntries((await reopen(a2)).model().entries.map((e) => [e.title, e]));
  assert.equal(m.X.password, 'vomPC'); assert.equal(m.Y.password, 'vomHandy'); assert.equal(m.Z.listId, g.id); assert.equal(m.Neu.password, 'n');
  await tick(); const c = await reopen(a2); a2.trashEntries([x]); a2.destroyEntries([x]); a2.merge(c);
  assert.ok(!a2.model().entries.some((e) => e.title === 'X'), 'gelöscht bleibt gelöscht');
});
test('Abgleich: zwei unabhängig angelegte Tresore', async () => {
  const a = await Vault.create(CODE); const b = await Vault.create(CODE);
  const row = { title: 'S', url: 'https://s.ch', username: 'u', password: 'p' };
  a.saveEntry({ ...row, listId: a.model().lists[0].id }); b.saveEntry({ ...row, listId: b.model().lists[0].id });
  b.saveEntry({ title: 'T', password: 'q', listId: b.addList('Verein') });
  assert.equal(a.merge(b), 'imported'); const m = (await reopen(a)).model();
  assert.equal(m.entries.length, 2); assert.deepEqual(m.lists.map((l) => l.name), ['Privat', 'Geschäftlich', 'Verein']);
});
test('Webseiten-Zuordnung', () => {
  const ok = (e, p) => matchScore(e, p) > 0;
  assert.ok(ok('https://accounts.google.com', 'https://mail.google.com')); assert.ok(ok('google.com', 'https://www.google.com'));
  assert.ok(!ok('https://google.com', 'https://google.com.evil.ch')); assert.ok(!ok('https://bank.ch', 'https://bank-ch.ch')); assert.ok(!ok('https://notbank.ch', 'https://bank.ch'));
  assert.ok(!ok('https://a.co.uk', 'https://b.co.uk')); assert.ok(!ok('https://ich.github.io', 'https://boese.github.io'));
  assert.ok(!ok('https://bank.ch', 'http://bank.ch')); assert.ok(ok('http://192.168.1.1', 'http://192.168.1.1')); assert.ok(!ok('http://192.168.1.1', 'http://192.168.1.2'));
  assert.ok(!ok('', 'https://a.ch')); assert.ok(!ok('javascript:alert(1)', 'https://a.ch')); assert.ok(!ok('androidapp://ch.sbb', 'https://ch.sbb'));
  assert.equal(siteOf('https://login.firma.co.uk/x'), 'firma.co.uk');
  assert.deepEqual(matching([{ id: 1, url: 'https://x.a.ch', modified: 9 }, { id: 2, url: 'https://a.ch', modified: 1 }, { id: 3, url: 'https://a.ch', trashed: true }], 'https://a.ch').map((e) => e.id), [2, 1]);
});
test('Google-Export', async () => {
  const rows = rowsFromCsv('\uFEFFname,url,username,password,note\r\nshop.ch,https://shop.ch/login,ich,"a,""b""","Zeile1\nZeile2"\r\nSBB,android://AbC==@ch.sbb.mobile/,ich,pw,\r\n');
  assert.equal(rows.length, 2); assert.equal(rows[0].password, 'a,"b"'); assert.equal(rows[0].notes, 'Zeile1\nZeile2'); assert.equal(rows[1].url, 'androidapp://ch.sbb.mobile');
  assert.throws(() => rowsFromCsv('foo,bar\n1,2'));
  const v = await Vault.create(CODE); const l = v.model().lists[0].id;
  assert.deepEqual(v.importRows(rows, l), { added: 2, skipped: 0 }); assert.deepEqual(v.importRows(rows, l), { added: 0, skipped: 2 });
});
test('Generator, Code-Regeln, Verschlüsselung des Abgleichs', async () => {
  for (let i = 0; i < 200; i++) { const p = generate(); assert.equal(p.length, 20); assert.match(p, /[a-z]/); assert.match(p, /[A-Z]/); assert.match(p, /\d/); assert.match(p, /[^\w]|_/); }
  assert.ok(codeProblem('1234')); assert.ok(codeProblem('1234567890')); assert.ok(codeProblem('aaaaaaaaaaaa')); assert.equal(codeProblem(CODE), null);
  const c = normalizePairing('k7qf-2mxd-9rta-4hwz'); const s = await seal(c, 'c2s', { a: 1 });
  assert.deepEqual(await unseal(c, 'c2s', s), { a: 1 }); await assert.rejects(unseal(c, 's2c', s)); s[20] ^= 1; await assert.rejects(unseal(c, 'c2s', s));
});

test('NAS: Adressen, Kennung, gelöschte Liste verliert nichts', async () => {
  assert.deepEqual(candidates('192.168.1.10'), ['https://192.168.1.10:5006', 'http://192.168.1.10:5005']); assert.deepEqual(candidates('ich.synology.me'), ['https://ich.synology.me:5006']); assert.throws(() => candidates('http://ich.synology.me')); assert.throws(() => candidates('a b'));
  const a = await Vault.create(CODE); const l = a.addList('Verein'); const b = await reopen(a); assert.equal(a.digest(), b.digest());
  await tick(); a.removeList(l); b.saveEntry({ listId: l, title: 'Neu', password: 'x' }); b.setNas({ address: 'n' });
  const a2 = await reopen(a); const b2 = await reopen(b); a2.merge(await reopen(b)); b2.merge(await reopen(a));
  for (const v of [a2, b2]) { const e = v.model().entries.find((x) => x.title === 'Neu'); assert.ok(e && !e.trashed); assert.equal(v.nas().address, 'n'); }
  const c = await reopen(a2); c.merge(await reopen(b2)); const d = await reopen(c); d.merge(await reopen(c)); assert.equal(d.digest(), c.digest(), 'zweite Runde ändert nichts');
});

test('Zahlencode: Regeln, neuester gewinnt, nicht im Klartext', async () => {
  const a = await Vault.create(CODE); await assert.rejects(a.setPin('123')); await assert.rejects(a.setPin('1234')); await assert.rejects(a.setPin('7777')); await a.setPin('4831');
  const b = await reopen(a); assert.equal(b.pin().at, a.pin().at); assert.ok(!JSON.stringify(a.pin()).includes('4831')); await b.setPin('5926'); assert.notEqual(a.digest(), b.digest()); a.merge(await reopen(b)); assert.equal(a.pin().hash, b.pin().hash); b.merge(await reopen(a)); assert.equal(b.digest(), a.digest());
});
