// Wird vom Android-Test SyncTest gestartet: echter PC-Client gegen echten Handy-Empfaenger.
import { PhoneClient } from '../src/sync.js'; import { Vault, credentialsFor } from '../src/vault.js';
const [,, port, pair, code] = process.argv; const c = await credentialsFor(Buffer.from(code, 'base64').toString('utf8'));
const bad = await new PhoneClient(`127.0.0.1:${port}`, 'AAAA-AAAA-AAAA-AAAA').hello().catch((e) => e.message);
const p = new PhoneClient(`127.0.0.1:${port}`, pair); const hi = await p.hello(); const got = await p.get();
const v = await Vault.open(got.vault, c); const phoneTitles = v.model().entries.map((e) => `${e.title}:${e.password}`);
v.saveEntry({ listId: v.model().lists[0].id, title: 'Vom PC', password: 'ü&<x>', url: 'https://pc.example' });
const r = await p.put(await v.save(), got.rev);
const stale = await p.put(await v.save(), got.rev).catch((e) => e.message);
console.log(JSON.stringify({ bad, hasVault: hi.hasVault, phoneTitles, needsCode: r.needsCode, stale }));
