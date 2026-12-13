# Lokálny build a vydávanie verzií

## Požiadavky a zostavenie Android aplikácie

Kompilácia vyžaduje `JDK 17` a Android SDK (`compileSdk 36`, `minSdk 29`, Gradle `8.11.1`). Projekt pokrýva `219` jednotkových testov JVM v `43` testovacích súboroch.

```bash
./gradlew testDebugUnitTest assembleRelease
```

Pre rýchlu debug zostavu bez podpisového kľúča release verzie:

```bash
./gradlew testDebugUnitTest assembleDebug
```

## Testovanie skriptov plánovaných výluk

Jednotkové testy parsera výluk ŽSR a ZSSK možno spustiť iba so štandardnou knižnicou Pythonu alebo v prostredí s nainštalovaným [`scripts/planned_closures/requirements.txt`](https://github.com/cMonedula/cmeliak/blob/main/scripts/planned_closures/requirements.txt):

```bash
python -m unittest scripts/planned_closures/test_parser.py -v
```

Lokálne vygenerovanie dát výluk zo živých zdrojov alebo z vlastného PDF:

```bash
python scripts/planned_closures/fetch_planned_closures.py --output planned_closures.json
python scripts/planned_closures/fetch_planned_closures.py --local-zsr-pdf cesta/k/povolene.pdf --skip-network --output planned_closures.json
```

## Verziovanie, podpisovanie a CI vydávanie

Číslo zostavenia `versionCode` sa v [`app/build.gradle.kts`](https://github.com/cMonedula/cmeliak/blob/main/app/build.gradle.kts) počíta monotónne z časovej značky (`(nowEpochSec - 1_793_000_000) / 10`), vďaka čomu novší lokálny aj CI balík aktualizuje staršiu inštaláciu bez chyby downgradu.

Podpisový kľúč sa načítava z premenných prostredia `CMELIAK_KEYSTORE_*`, lokálneho súboru `keystore.properties` (vylúčeného v `.gitignore`) alebo z GitHub Secrets (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`). Workflow [`.github/workflows/release.yml`](https://github.com/cMonedula/cmeliak/blob/main/.github/workflows/release.yml) po každom pushnutom tagu `v*` spustí testy, zostaví a podpíše release APK a publikuje GitHub Release s kontrolným súčtom `.sha256`.
