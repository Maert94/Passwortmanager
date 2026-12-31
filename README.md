# Lokaler Passwortmanager

Zwei Programme, ein Tresor-Format, kein Cloud-Dienst. Im Moment wird nur die Handy-App weiterentwickelt; die PC-App pausiert.

**Handy-App laden:** [Passwoerter.apk](https://github.com/Maert94/Passwortmanager/raw/apk/Passwoerter.apk), Anleitung in [ANLEITUNG.txt](ANLEITUNG.txt).

- `chrome/` – PC-App als Chrome-Erweiterung (JavaScript). Bauen: `npm ci && npm run build`, Ergebnis in `dist/`.
- `android/` – Handy-App (Kotlin). Bauen: `gradle :app:assembleRelease` mit Android SDK 36, Signatur über `PW_KEYSTORE` und `PW_KEYSTORE_PASS`.

## Sicherheit
- **Format:** KDBX 4 (KeePass) mit AES-256 und Argon2id (64 MB, 3 Durchgänge). Mit dem Code auch in KeePassXC und anderen KeePass-Programmen lesbar.
- **PC:** Der Code öffnet den Tresor. Entsperrte Daten liegen nur im Arbeitsspeicher von Chrome.
- **Handy:** Ein AES-256-Schlüssel, den der Sicherheitschip nur nach Fingerabdruck freigibt, verschlüsselt den Tresor und dessen langen Wiederherstellungscode. Danach prüft die App den 4-stelligen Zahlencode, höchstens 5 Versuche. Die 4 Zahlen öffnen die Tresor-Datei nie allein: Sie hängen am Handy und am Finger. Die Datei auf der NAS schützt der lange Code.
- **Zahlencode zurücksetzen:** Eine Datei `Zahlencode.txt` mit 4 Zahlen im Tresor-Ordner der NAS. Wer dort schreiben darf, kann den Zahlencode ändern, braucht zum Öffnen aber trotzdem Handy und Finger.
- **Updates:** Beim Start (höchstens alle 6 Stunden) und auf Knopfdruck gesucht, installiert nur nach Bestätigung, vom Zweig `apk` dieses Repositorys (`version.json` und APK). Prüfsumme prüft die App, die Signatur erzwingt Android. Neue Version bereitstellen: `./veroeffentlichen.sh Passwoerter.apk "Neuerung"`. Der Signaturschlüssel gehört nie in dieses Repository.
- **Eintragen:** Nur nach Klick, nur auf der gespeicherten Domain, nie auf http-Seiten bei https-Logins. Verdeckte oder unsichtbare Auswahl nimmt keine Klicks an.
- **Abgleich:** Nur solange die Seite „Abgleich“ auf dem Handy offen ist, Port 47615 im eigenen WLAN, AES-256-GCM mit 80-Bit-Kopplungscode.
- **NAS:** Eine KDBX-Datei. Das Handy nutzt die File-Station-Schnittstelle der Synology (HTTPS, Port 5001, gemerktes Zertifikat, siehe `Dsm.kt`), sonst WebDAV (`Nas.kt`). Jede Runde: holen, zusammenführen, nur bei Unterschieden schreiben, zurücklesen. Nach einem abgelehnten Passwort versucht es die App nicht von selbst weiter. Der NAS-Zugang liegt im verschlüsselten Tresor.
- **Nicht geschützt:** Schadsoftware auf einem entsperrten Gerät. Der Code wurde nicht von unabhängiger Stelle geprüft.

## Tests
- `chrome`: `npm test` und `node test/e2e.mjs` (Playwright)
- NAS: `bash chrome/test/webdav-server.sh 5005 5006` (Apache), dann `node test/nas-e2e.mjs`
- `android`: `gradle :app:testDebugUnitTest` (der Abgleich-Test startet den echten PC-Client mit Node)
