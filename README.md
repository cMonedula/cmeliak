# Čmeliak 🚂

Rýchla, 100 % offline-first natívna Android aplikácia (Kotlin + Jetpack Compose) pre cestovanie vlakmi po Slovensku.

> **Verejný náhľad (`1.0.1-preview`):** Aplikácia je v aktívnom vývoji a testuje sa v reálnej prevádzke. Predkompilovaný inštalačný balík `.apk` nájdeš v sekcii **[Releases](../../releases)** (pre inštaláciu stačí povoliť inštaláciu z neznámych zdrojov; preview verzie môžu byť podpísané testovacím kľúčom).

---

## Hlavné funkcie

### 🔍 Offline vyhľadávač spojov & stanice ŽSR
- **Bleskový offline CSA router (GTFS ŽSR):** vyhľadávanie priamych aj prestupných spojov za pár milisekúnd bez pripojenia na internet, s aktualizáciou oficiálneho grafikonu priamo z `data.slovensko.sk`.
- **Cez stanicu (VIA) & spiatočné na 1 klik:** zadaj prestupnú stanicu (napr. pri výlukách) alebo jedným ťuknutím vyhľadaj spiatočný spoj s automatickým časom po príchode.
- **Odhad ceny a tarifných km ZSSK:** orientačný výpočet ceny 2. triedy podľa kilometrickej tarify ZSSK priamo vo výsledkoch vrátane prepínača zliav (*Obyčajný / Študent 50 % / Senior 62+ / Bezplatne 100 %*).
- **Podrobné filtre & odchody:** *Odchod od / Príchod do*, *Len priame*, *Len z uvedených bodov*, limit pešieho presunu, najbližšia stanica cez GPS, offline tabuľa odchodov (vrátane priamych vozňov / párových Fatranov) a 1-klik preklik na **živé informačné tabule ŽSR (nástupištia)** a `mapa.zsr.sk`.
- **Údaje o staniciach zo ŽSR:** adresa, nástupištia, bezbariérový prístup (PRM), elektronické tabule, rozhlas, WC / Eurokľúč a parkovanie s lokálnou offline cache a navigáciou.

### 🎫 Vektorová peňaženka lístkov
- **Multi-import dokladov:** viacstranové PDF, dlhé skladané PNG/JPG obrázky, ZIP balíky zo ZSSK e-shopu aj priame zdieľanie z e-mailu, galérie či správcu súborov (vrátane MIUI/HyperOS).
- **Krištáľovo čistý vektorový Aztec kód:** presná 1:1 rekonštrukcia bitovej matice (celoobrazovkový režim na 100 % jas + ochrana proti nežiaducemu invertovaniu v *Xiaomi Force Dark Mode*).
- **Prehľadné zoradenie, zlučovanie & úprava trás:** jasné zvýraznenie najbližšej alebo práve prebiehajúcej cesty, archív uplynutých lístkov, farebne rozlíšené zlučovanie nadväzujúcich lístkov po dňoch, **skracovanie zastávok / nahrádzanie spojov v trase bez zmeny lístka** (s automatickým promptom pri prekrývajúcich sa lístkoch), poznámka k miestu (`💺 Miesto`) a železničný denník štatistík.
- **Záloha a prenos dát (JSON):** export a bezduplicitná obnova lístkov, zlúčených trás, obľúbených spojení a nastavení (prihlasovacie údaje do ZSSK sa nikdy neexportujú).

### 📢 Živé mimoriadnosti na trati
- **Oddelené zdroje podľa dopravcov:** vstavaný feed **ZSSK** (Mastodon RSS) a **ČD** (`cd.cz` RSS), voliteľné sloty pre RegioJet, Leo Express, ÖBB aj vlastný self-hosted RSS/JSON hook.
- **Prísny slovenský filter:** automaticky odfiltruje domáce české výluky/NAD, ktoré nezasahujú na Slovensko, a upozorní priamo pri dotknutom spoji alebo lístku.

### 🚆 Dopravcovia, E-shop & Rozpis cesty
- **Autentický branding dopravcov:** rozpoznávanie a farebné rozlíšenie **ZSSK**, **RegioJet**, **Leo Express**, **ČD**, **ÖBB**, **MÁV / GYSEV** a **TREŽ** naprieč vyhľadávaním, odchodmi, rozpisom aj Now Barom + priame presmerovanie do appky alebo prehliadača.
- **Vstavaný ZSSK E-shop:** WebView s tmavým režimom, voliteľným šifrovaným auto-prihlásením (Android Keystore) a automatickým zachytením stiahnutých lístkov.
- **Offline mapa trasy & „Kde som? (GPS)“:** prehľad zastávok na mape Slovenska s voliteľným sledovaním polohy a rýchlosti na vyžiadanie (vypína sa okamžite po zatvorení, šetrí batériu).

### 🔔 One UI 9 Now Bar, Live Updates & Widgety
- **Natívny Android 16/17 Live Update + vylepšený fallback (Android 10–15):** farebné segmenty podľa dopravcov, odpočet po ďalšiu zastávku, 0 % batérie **auto-pripnutie 15 min pred odchodom**, nezávislé meškanie pre každý spoj s ručným zadaním minút (`-10/-5/-1/+1/+5/+10` aj presné číslo), **upozornenie na ohrozený prípoj** s predvyplnením náhradného vyhľadávania a prepínač súkromia na zamknutej obrazovke.
- **Voliteľná šetrná GPS kontrola meškania:** v čase očakávaného príchodu jednorazovo overí polohu (vyžaduje Presnú polohu + Polohu vždy povolenú, nebeží v šetriči batérie, filtruje slabý signál pod 50 % istoty a meškania pod 3 min) a ponúkne schválenie alebo úpravu meškania do Now Bar.
- **Material You / AMOLED / One UI 9 téma & 3 widgety:** živé prepínanie vzhľadu aplikácie aj widgetov (*Boarding Pass*, *Obľúbená trasa*, *Odchodová tabuľa*) vrátane čisto čierneho AMOLED Material režimu s plnou kompatibilitou od Androidu 10 + export do Samsung Kalendára s natívnou ikonou vláčika.
- **Prístupnosť & tablety:** podpora TalkBack sémantiky, 48 dp dotykové plochy, škálovanie písma do 200 %, rešpektovanie redukcie animácií a dvojstĺpcové rozloženie na tabletoch a skladacích telefónoch.

---

## Lokálny build

Vyžaduje **JDK 17** a **Android SDK (`compileSdk 36`, `minSdk 29`)**:

```bash
./gradlew testDebugUnitTest assembleRelease
```

## Vydanie verzie cez GitHub Actions

Workflow [`.github/workflows/release.yml`](.github/workflows/release.yml) automaticky spustí unit testy, zostaví release APK a publikuje GitHub Release s `.apk` a `.sha256`:
- **Tagom:** `git tag v1.0.0-preview && git push origin v1.0.0-preview` *(tagy obsahujúce pomlčku `-` sa automaticky označia ako Pre-release)*, alebo
- **Ručne:** v karte **Actions → Release APK → Run workflow**.

*(Voliteľné podpisovanie vlastným release kľúčom: v repozitári nastav GitHub Secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`. Bez nich sa preview APK podpíše štandardným debug kľúčom.)*
