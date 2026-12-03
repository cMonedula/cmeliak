# Čmeliak

Oficiálne železničné aplikácie často zlyhajú v tuneloch bez dátového signálu, pretože na zobrazenie lístka alebo odchodov pýtajú pripojenie k internetu. Čmeliak je offline-first Android aplikácia v Kotline a Jetpack Compose (`minSdk 29`, `compileSdk 36`), ktorá drží grafikon ŽSR aj Aztec matice lístkov priamo v pamäti zariadenia.

Pribalený balík [`app/src/main/assets/gtfs.zip`](app/src/main/assets/gtfs.zip) od `iTranSys, s.r.o.` (verzia `20261113`, platnosť `20251214` až `20261212`) obsahuje `877` staníc vrátane `702` slovenských bodov s prefixom `56`, `2 147` trás, `2 305` spojov a `29 742` zastavení dopravcov ZSSK, RegioJet, Leo Express, Leo Express Slovensko a TREŽ. Inštalačné balíky `.apk` spolu s kontrolnými súčtami `.sha256` ležia v sekcii [Releases](../../releases).

## Vyhľadávanie spojov, dva grafikony a železničná mapa

Cestovný poriadok sa neťahá po každom ťuknutí z internetu. Vrstvový algoritmus Connection Scan Algorithm v [`CsaRouter.kt`](app/src/main/java/sk/cmeliak/app/gtfs/CsaRouter.kt) počíta priame aj prestupné spojenia nad dátami v RAM za niekoľko milisekúnd a pri signále vie grafikon obnoviť z `data.slovensko.sk`. Keď v decembri vyjde nový ročný grafikon s budúcim dátumom platnosti `feed_start_date`, [`GtfsTimetableSet.kt`](app/src/main/java/sk/cmeliak/app/gtfs/GtfsTimetableSet.kt) a [`GtfsRepository.kt`](app/src/main/java/sk/cmeliak/app/gtfs/GtfsRepository.kt) uchovajú v pamäti aj na disku oba súbory (`gtfs_zsr_current.zip` a `gtfs_zsr_upcoming.zip`). Vyhľadávanie spojov, tabuľa odchodov aj lístky vyberajú grafikon podľa dátumu cesty vrátane prípadov, keď cesta tam ide na starý a návrat na nový GVD, pričom po nástupe platnosti sa budúci grafikon automaticky povýši na aktívny.

Základná obrazovka drží výber staníc, kalendár (`DatePickerDialog`), výber minúty (`TimePicker`), prepínač odchodu alebo príchodu, prejazdnú stanicu VIA a zľavový profil pre orientačný výpočet ceny 2. triedy ZSSK v [`ZsskTariffCalculator.kt`](app/src/main/java/sk/cmeliak/app/gtfs/ZsskTariffCalculator.kt). Podrobné obmedzenia sme presunuli do spodného listu **Rozšírené možnosti**, nech hlavný formulár nezaberá celú obrazovku prepínačmi.

| Filter | Povolené hodnoty | Technické správanie |
|---|---|---|
| Maximálny počet prestupov | `0` až `4` | Pri rovnakom čase príchodu vyhráva variant s menším počtom prestupov |
| Čas na prestup | min. `2` až `30 min`, max. `15 min` až `6 hod` | Vrstvy CSA zahodia príliš krátke prestupy aj dlhé nočné čakania |
| Peší prechod | vypnutý alebo `200` až `1 400 m` po `200 m` | Prechody medzi stanicami predpočítava `GtfsLoader.kt` do vzdialenosti `1 400 m` |
| Preprava osôb na vozíku | zapnuté alebo vypnuté | Filtruje podľa stĺpca `wheelchair_accessible` (`1 016` z `2 305` spojov má `1`) |
| Typy spojov | `10` kategórií (`Os`, `R/Zr`, `RR/RRR`, `REX`, `Ex`, `IC`, `SC`, `EC`, `EN`, `Ostatné`) | Ponúka hromadné označenie aj obnovenie predvolených možností |
| Spiatočná cesta | vlastný dátum a čas návratu | Prepína výsledky `Cesta tam` a `Spiatočná cesta` nad zoznamom |

Geografický podklad [`sk_rail_network.json`](app/src/main/assets/sk_rail_network.json) a [`RailTrackNetwork.kt`](app/src/main/java/sk/cmeliak/app/geo/RailTrackNetwork.kt) vykresľujú trasy v detaile cesty aj v štatistikách po reálnych slovenských železničných koridoroch s prepínačom medzi detailom a celým Slovenskom. Vizuál cesty dopĺňa `24` železničných ilustrácií vo formáte WebP v [`RouteBannerCatalog.kt`](app/src/main/java/sk/cmeliak/app/ui/RouteBannerCatalog.kt), predpoveď počasia pre cieľovú stanicu z Open-Meteo a orientácia obľúbených trás podľa najbližšej stanice cez `FavoriteRouteOrdering`. Údaje staníc ŽSR o nástupištiach, prístupnosti PRM, tabuliach, rozhlase, Eurokľúči na WC a parkovaní sa ukladajú do lokálnej cache spolu s odkazmi na `mapa.zsr.sk`.

## Peňaženka lístkov a oprava Aztec kódov

Štandardný ZSSK PDF doklad vkladá `87×87` Aztec kód so `17` vrstvami, no rastrové vykresľovanie PDF dokáže rozmazať stredový zameriavací vzor a posunúť vzorkovanie okrajových modulov. Sprievodcov skener potom kód načíta s oneskorením alebo ho odmietne.

Trieda [`AztecMatrixRepairer.kt`](app/src/main/java/sk/cmeliak/app/tickets/AztecMatrixRepairer.kt) preženie všetky špirálové dátové aj paritné slová cez `ReedSolomonDecoder`, nanovo vykreslí stredový vzor, `AZTEC_PARAM` mode message aj referenčnú mriežku a výsledok dekóduje na `0` chýb. Zbalená `87×87` matica zaberie `947` bajtov a vykresľuje sa vektorovo 1:1 na bielom podklade so zónou pokoja pri `100 %` jase, pričom vypnutý parameter `setForceDarkAllowed(false)` bráni nadstavbám Xiaomi HyperOS a MIUI prevrátiť biely lístok do tmavého negatívu. V detaile lístka možno uložiť samostatne **Vozeň** a **Miesto** cez [`SeatNoteFormatter.kt`](app/src/main/java/sk/cmeliak/app/tickets/SeatNoteFormatter.kt) a akcia späť počas zlučovania lístkov zruší len režim zlučovania bez zatvorenia aplikácie.

Zdieľanie PDF, obrázkov alebo ZIP archívov z externých aplikácií zachytáva [`TicketShareActivity.kt`](app/src/main/java/sk/cmeliak/app/TicketShareActivity.kt). Ak prvý prechod cez `PdfRenderer` zlyhá, [`TicketImportFallbackHelper.kt`](app/src/main/java/sk/cmeliak/app/tickets/TicketImportFallbackHelper.kt) vytiahne vložené JPEG prúdy zo surových bajtov PDF alebo spustí hĺbkový scan vo viacerých rozlíšeniach a rotáciách, a nedočítané doklady dočasne podrží v `cacheDir/pending_imports` (limit `10` súborov, max. `7` dní) na automatické opakovanie.

## Now Bar, meškania a GPS kontrola

Pripnutý spoj beží v Android 16 a 17 Live Updates aj v One UI 9 Now Bar, pričom staršie verzie od Androidu 10 dostávajú bežnú notifikáciu s priebehom. Jednorazový budík `AlarmManager` vie lístok pripnúť `15` minút pred odchodom a farebne odlíši dopravcov ZSSK, RegioJet, Leo Express, ČD, ÖBB, MÁV/GYSEV a TREŽ.

Meškania sa držia v `segmentDelays` oddelene pre každý vlakový úsek v rozsahu `0` až `240` minút s krokmi `-10`, `-5`, `-1`, `+1`, `+5`, `+10` a priamym zadaním čísla. V sekunde príchodu prvého vlaku sa jeho meškanie vynuluje a nasledujúci spoj štartuje s `0` minútami; ak meškanie skráti prestup pod `2` minúty alebo prekryje odchod prípoja, notifikácia ponúkne predvyplnené vyhľadanie náhradného spoja.

Sledovanie meškania cez GPS vyžaduje iba presnú polohu v popredí (`ACCESS_FINE_LOCATION` a `FOREGROUND_SERVICE_LOCATION` bez `ACCESS_BACKGROUND_LOCATION`). Služba [`ActiveTripService.kt`](app/src/main/java/sk/cmeliak/app/trip/ActiveTripService.kt) budí zariadenie cez `AlarmManager` pri príchode a odchode zastávok vrátane nástupnej stanice, drží `PARTIAL_WAKE_LOCK` najviac `25 s` a dopytuje `GPS_PROVIDER` aj `FUSED_PROVIDER` alebo `NETWORK_PROVIDER` s limitom `20 s`. Používateľ si v nastaveniach nastaví minimálnu istotu (`20 %` až `95 %`, predvolene `50 %`), minimálne meškanie (`1` až `30` minút, predvolene `4` minúty), voliteľný beh počas šetriča batérie aj voliteľné presné budíky.

## Rozhranie One UI 9, mimoriadnosti a bezpečnosť

Aplikácia ponúka témy `Material You`, `AMOLED` a `One UI 9`, tri widgety domovskej obrazovky (*Boarding Pass*, *Obľúbená trasa*, *Odchodová tabuľa*), dlaždicu rýchlych nastavení *Čmeliak Lístok*, export do Samsung Kalendára a `4` prepínateľné adaptívne ikony v [`AppIconManager.kt`](app/src/main/java/sk/cmeliak/app/system/AppIconManager.kt). Rozhranie One UI 9 stavia na knižnici `Haze` `1.5.4`, Focus Block kontajneroch, kapsulových prepínačoch a plynulom miznutí nadpisov pri rolovaní, pričom efekty rozmazania sa automaticky vypínajú pri šetriči batérie a všetky emoji v používateľskom texte nahradili vektorové ikony.

Hlásenia o výlukách sa sťahujú z oddelených RSS zdrojov ZSSK a ČD s voliteľnými slotmi pre RegioJet, Leo Express, ÖBB a vlastný HTTPS endpoint. Vstavaný WebView pre `predaj.zssk.sk` zachytí stiahnuté PDF, obrázky aj ZIP archívy priamo do peňaženky, kým lokálna bezpečnosť stojí na nasledujúcich prvkoch:

- Úložisko lístkov a skupín ciest v [`LocalVaultCipher.kt`](app/src/main/java/sk/cmeliak/app/security/LocalVaultCipher.kt) aj prihlasovacie údaje v [`ZsskCredentialStore.kt`](app/src/main/java/sk/cmeliak/app/webview/ZsskCredentialStore.kt) sú šifrované cez Android Keystore (`AES/GCM/NoPadding`, 256-bit kľúč), pričom heslo ZSSK sa dešifruje až v okamihu použitia a neexportuje sa v JSON zálohách.
- [`SecurityValidators.kt`](app/src/main/java/sk/cmeliak/app/security/SecurityValidators.kt) obmedzuje autofill hesla aj `CmeliakDownloadBridge` výhradne na overené `https` domény `zssk.sk`, blokuje privátne IP a `http://` pri presmerovaniach a prijíma len externé `content://` URI mimo vlastného `FileProvider`a.
- Manifest nastavuje `android:allowBackup="false"`, `android:usesCleartextTraffic="false"`, neexportovanú `MainActivity`, interný [`CmeliakWidgetActionReceiver.kt`](app/src/main/java/sk/cmeliak/app/system/CmeliakWidgetActionReceiver.kt) a predvolené skrytie trasy na zamknutej obrazovke; [`BoundedIo.kt`](app/src/main/java/sk/cmeliak/app/security/BoundedIo.kt) stráži veľkosť sťahovaní aj ZIP dekompresie a [`proguard-rules.pro`](app/proguard-rules.pro) povoľuje R8 obfuskáciu v release zostavách.

## Lokálny build a vydávanie verzií

Kompilácia vyžaduje `JDK 17` a Android SDK (`compileSdk 36`, `minSdk 29`, Gradle `8.11.1`). Projekt pokrýva `101` JVM jednotkových testov v `21` testovacích súboroch.

```bash
./gradlew testDebugUnitTest assembleRelease
```

Číslo zostavenia `versionCode` sa odvodzuje monotónne z časovej značky (`(nowEpochSec - 1_793_000_000) / 10`), vďaka čomu novší lokálny aj CI balík plynule aktualizuje staršiu inštaláciu bez chyby downgradu. Podpisový kľúč sa berie z premenných prostredia `CMELIAK_KEYSTORE_*`, lokálneho súboru `keystore.properties` (vylúčeného v `.gitignore`) alebo z GitHub Secrets (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`). Workflow [`.github/workflows/release.yml`](.github/workflows/release.yml) po každom pushnutom tagu `v*` spustí testy, zostaví a podpíše release APK a publikuje GitHub Release s kontrolným súčtom `.sha256`.
