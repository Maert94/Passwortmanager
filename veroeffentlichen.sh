#!/bin/sh
# Stellt eine Version fuer den Update-Knopf bereit: ./veroeffentlichen.sh Passwoerter.apk "Neuerung 1" "Neuerung 2"
# Legt version.json und die APK auf den Zweig "apk" des Repositorys (wie bei Kira). Nur die signierte APK, nie den Schluessel.
set -e; A=$(realpath "$1"); shift; R=$(dirname "$(realpath "$0")"); U=$(git -C "$R" remote get-url origin); D=$(mktemp -d); cp "$A" "$D/Passwoerter.apk"; cd "$D"
B=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1); "$B/apksigner" verify --min-sdk-version 29 Passwoerter.apk
"$B/aapt" dump badging Passwoerter.apk > /tmp/badging.txt
python3 - "$@" <<'PY'
import sys,json,hashlib,re
b=open('/tmp/badging.txt').read(); d=open('Passwoerter.apk','rb').read(); assert "package: name='lokal.passwort'" in b and 'application-debuggable' not in b
json.dump({'code':int(re.search(r"versionCode='(\d+)'",b)[1]),'name':re.search(r"versionName='([^']+)'",b)[1],'text':sys.argv[1:],'handy':{'file':'Passwoerter.apk','size':len(d),'sha256':hashlib.sha256(d).hexdigest()}},open('version.json','w'),ensure_ascii=False,indent=1)
PY
cat version.json; git init -q -b apk; git add -f Passwoerter.apk version.json; git -c user.name=Claude -c user.email=noreply@anthropic.com commit -qm "${MSG:-Version bereitstellen}"; git push -qf "$U" apk
