# Lokálny build a vydávanie verzií

## Požiadavky a zostavenie Android aplikácie

Kompilácia vyžaduje JDK 17 a Android SDK (`compileSdk 37.1`, `targetSdk 37`, `minSdk 29`, Kotlin `2.5.0`, AGP `9.5.3`, Gradle `9.9.4`). Projekt pokrýva 325 jednotkových testov JVM v 53 testovacích súboroch.

```bash
./gradlew :app:testDebugUnitTest :app:assembleRelease
```

Pre rýchlu debug zostavu bez podpisového kľúča release verzie:

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

## Testovanie Python skriptov

Všetky tri dátové pipeline majú samostatné jednotkové testy (spolu 24 testov):

```bash
python -m unittest scripts/czech_rail_gtfs/test_converter.py -v
python -m unittest scripts/historic_rail_gtfs/test_historic_builder.py -v
python -m unittest scripts/planned_closures/test_parser.py -v
```

Lokálne vygenerovanie dát výluk zo živých zdrojov alebo z vlastného PDF:

```bash
python scripts/planned_closures/fetch_planned_closures.py --output planned_closures.json
python scripts/planned_closures/fetch_planned_closures.py --local-zsr-pdf cesta/k/povolene.pdf --skip-network --output planned_closures.json
```

## Verziovanie, podpisovanie a CI vydávanie

Číslo zostavenia `versionCode` sa v [`app/build.gradle.kts`](https://github.com/cMonedula/cmeliak/blob/main/app/build.gradle.kts) počíta monotónne z časovej značky (`(nowEpochSec - 1_793_000_000) / 10`), vďaka čomu novší lokálny aj CI balík aktualizuje staršiu inštaláciu bez chyby downgradu.

Podpisový kľúč sa načítava z premenných prostredia `CMELIAK_KEYSTORE_*`, lokálneho súboru `keystore.properties` (vylúčeného v `.gitignore`) alebo z GitHub Secrets (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`). Automatizáciu zabezpečuje 6 workflowov v `.github/workflows/`:

| Workflow | Spúšťač | Výstup |
|---|---|---|
| `ci.yml` | Push alebo PR do `main` | Spustí `testDebugUnitTest` a `assembleDebug` |
| `deploy-pages.yml` | Push do `main` s úpravou `site/` alebo `templates/`, prípadne ručne | Publikuje web a offline generátor historických lístkov na GitHub Pages |
| `release.yml` | Tag `v*` alebo ručné spustenie | Zostaví podpísaný APK + `.sha256` a vytvorí GitHub Release |
| `update-czech-gtfs.yml` | Streda a nedeľa o 04:30 UTC alebo ručne | Nahrá `cz_rail_gtfs.zip` a `cz_historic_gtfs.zip` do vydania `cz-rail-gtfs-data` |
| `update-historic-gtfs.yml` | Push do `historic_timetable/` alebo `scripts/historic_rail_gtfs/`, streda a nedeľa o 05:00 UTC, alebo ručne | Nahrá `historic_rail_gtfs.zip`, `historic_events.json` a metadáta do `historic-rail-gtfs-data` |
| `update-planned-closures.yml` | Štvrtok o 16:30 UTC, denne o 05:30 UTC alebo ručne | Zapíše `planned_closures.json` do vetvy `planned-closures` |
