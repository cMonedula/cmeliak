# Čmeliak 🚂

Rýchla, 100 % offline-first natívna Android aplikácia (Kotlin + Jetpack Compose) pre cestovanie vlakmi po Slovensku.

## Hlavné funkcie
- **Offline vyhľadávač spojov (GTFS ŽSR + CSA router):** vyhľadávanie priamych aj prestupných spojov, filtrovanie pešieho presunu, režim *Len z uvedených bodov*, najbližšia stanica cez GPS a offline odchodová tabuľa staníc (vrátane priamych vozňov / párových Fatranov).
- **Vektorová peňaženka ZSSK lístkov:** import PDF, PNG/JPG aj ZIP lístkov, presné vektorové vykreslenie Aztec kódu (1:1 celoobrazovkový režim na 100 % jas), spájanie nadväzujúcich lístkov do jednej trasy.
- **Vstavaný ZSSK E-shop:** WebView s tmavým režimom, voliteľným šifrovaným auto-prihlásením (Android Keystore) a automatickým zachytením stiahnutých PDF lístkov.
- **Podpora všetkých dopravcov v GTFS:** ZSSK, RegioJet, Leo Express, České dráhy (Můj vlak), ÖBB a TREŽ s automatickým presmerovaním do appky alebo prehliadača.
- **One UI 9 Now Bar & Android 16/17 Live Updates:** živý priebeh jazdy s farebnými úsekmi, prestupmi, odpočtom a dynamickým akčným tlačidlom podľa aktuálneho dopravcu.
- **Material You / One UI 9 téma + 3 widgety:** živé prepínanie vzhľadu aplikácie aj widgetov (Boarding Pass, Obľúbená trasa, Odchodová tabuľa) + export do Samsung Kalendára s natívnou ikonou vláčika.

## Lokálny build
Vyžaduje **JDK 17** a **Android SDK (compileSdk 36)**:
```bash
./gradlew testDebugUnitTest assembleRelease
```

## Vydanie verzie cez GitHub Actions
Workflow [`.github/workflows/release.yml`](.github/workflows/release.yml) automaticky otestuje, zostaví a zverejní APK + SHA-256 súčet:
- **Tagom:** `git tag v0.1.0-preview.1 && git push origin v0.1.0-preview.1` (tagy s pomlčkou sa automaticky označia ako *Pre-release*), alebo
- **Ručne:** v karte **Actions → Release APK → Run workflow**.

*(Voliteľné podpisovanie vlastným release kľúčom: v repozitári nastav GitHub Secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`. Bez nich sa preview APK podpíše štandardným debug kľúčom.)*
