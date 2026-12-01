# Čmeliak

Oficiálne železničné aplikácie často padajú na tom najzákladnejšom úkone, pretože na zobrazenie lístka alebo odchodov pýtajú dátové pripojenie v tuneli bez signálu. Čmeliak je offline-first Android aplikácia v Kotline a Jetpack Compose (`minSdk 29`, `compileSdk 36`), ktorá drží celý grafikon ŽSR aj Aztec matice lístkov priamo v pamäti zariadenia.

Pribalený balík [`app/src/main/assets/gtfs.zip`](app/src/main/assets/gtfs.zip) od `iTranSys, s.r.o.` (verzia `20261113`, platnosť `20251214` až `20261212`) obsahuje `877` staníc vrátane `702` slovenských bodov s prefixom `56`, `2 147` trás, `2 305` spojov a `29 742` zastavení dopravcov ZSSK, RegioJet, Leo Express, Leo Express Slovensko a TREŽ. Inštalačné balíky `.apk` spolu s kontrolnými súčtami `.sha256` ležia v sekcii [Releases](../../releases).

## Vyhľadávanie spojov a vrstvový CSA router

Cestovný poriadok sa neťahá po každom ťuknutí z internetu. Vrstvový algoritmus Connection Scan Algorithm v [`CsaRouter.kt`](app/src/main/java/sk/cmeliak/app/gtfs/CsaRouter.kt) počíta priame aj prestupné spojenia nad dátami v RAM za niekoľko milisekúnd a ak má cestujúci signál, vie si grafikon jedným ťuknutím obnoviť priamo z `data.slovensko.sk`.

Základná obrazovka drží iba výber staníc, priamy kalendár (`DatePickerDialog`), výber presnej minúty (`TimePicker`), prepínač odchodu alebo príchodu, prejazdnú stanicu VIA a zľavový profil pre orientačný výpočet ceny 2. triedy ZSSK v [`ZsskTariffCalculator.kt`](app/src/main/java/sk/cmeliak/app/gtfs/ZsskTariffCalculator.kt). Podrobné obmedzenia sme presunuli do spodného listu **Rozšírené možnosti**, nech hlavný formulár nezaberá celú obrazovku zbytočnými prepínačmi.

| Filter | Povolené hodnoty | Technické správanie |
|---|---|---|
| Maximálny počet prestupov | `0` až `4` | Pri rovnakom čase príchodu vyhráva variant s menším počtom prestupov |
| Čas na prestup | min. `2` až `30 min`, max. `15 min` až `6 hod` | Vrstvy CSA zahodia príliš krátke prestupy aj dlhé nočné čakania |
| Peší prechod | vypnutý alebo `200` až `1 400 m` po `200 m` | Prechody medzi stanicami predpočítava `GtfsLoader.kt` do vzdialenosti `1 400 m` |
| Preprava osôb na vozíku | zapnuté alebo vypnuté | Filtruje podľa stĺpca `wheelchair_accessible` (`1 016` z `2 305` spojov má `1`) |
| Typy spojov | `10` kategórií (`Os`, `R/Zr`, `RR/RRR`, `REX`, `Ex`, `IC`, `SC`, `EC`, `EN`, `Ostatné`) | Ponúka hromadné označenie aj obnovenie predvolených možností |
| Spiatočná cesta | vlastný dátum a čas návratu | Prepína výsledky `Cesta tam` a `Spiatočná cesta` nad jedným zoznamom |

Obľúbené trasy nečakajú na ručné prehadzovanie. Trieda `FavoriteRouteOrdering` ich podľa poslednej známej GPS polohy zoradí od najbližšej stanice a ak je cieľ bližšie ako štart o viac než `500 m`, smer automaticky otočí. Voľba najbližšej stanice cez GPS pritom funguje rovnako v poli `Odkiaľ`, `Cez` aj `Kam`, pričom údaje staníc ŽSR o nástupištiach, prístupnosti PRM, tabuliach, rozhlase, Eurokľúči na WC a parkovaní sa ukladajú do lokálnej cache spolu s odkazmi na `mapa.zsr.sk`.

## Peňaženka lístkov a oprava Aztec kódov

Štandardný ZSSK PDF doklad vkladá ostrý `87×87` Aztec kód so `17` vrstvami, lenže vykresľovanie PDF na rastrovú obrazovku dokáže rozmazať stredový zameriavací vzor a posunúť vzorkovanie okrajových modulov o desiatky bitov. Sprievodcov skener potom v lepšom prípade váha a v horšom kód vôbec nenačíta, zatiaľ čo pôvodný súbor zaberá stovky kilobajtov v pamäti.

Čmeliak poškodenú maticu neuloží v surovom stave. Trieda [`AztecMatrixRepairer.kt`](app/src/main/java/sk/cmeliak/app/tickets/AztecMatrixRepairer.kt) preženie všetky špirálové dátové aj paritné slová cez `ReedSolomonDecoder`, nanovo vykreslí stredový vzor, `AZTEC_PARAM` mode message aj referenčnú mriežku a výsledok znova dekóduje na presne `0` chýb. Rovnaká kontrola pri štarte opraví aj staršie už uložené lístky bez ich opätovného nahrávania.

Zbalená `87×87` matica zaberie iba `947` bajtov a vykresľuje sa vektorovo 1:1 na bielom podklade so zónou pokoja pri `100 %` jase. Vypnutý parameter `setForceDarkAllowed(false)` bráni nadstavbám Xiaomi HyperOS a MIUI v tom, aby z bieleho lístka spravili nečitelný tmavý negatív. Ak používateľ znova nahrá doklad s rovnakým traťovým číslom `documentNumber`, aplikácia porovná rozdiely voči uloženému záznamu, zachová pôvodné `id`, poznámku k sedadlu aj zlúčené trasy a pregeneruje samotný Aztec kód.

Stáva sa, že stiahnutý doklad z webu zlyhá pri prvom rýchlom prechode cez `PdfRenderer`. Záložný mechanizmus v [`TicketImportFallbackHelper.kt`](app/src/main/java/sk/cmeliak/app/tickets/TicketImportFallbackHelper.kt) vtedy vytiahne vložené JPEG prúdy priamo zo surových bajtov PDF cez `extractEmbeddedJpegsFromPdf`, prípadne spustí render na šírku `3 400` px a `1 800` px, jemnejšiu 3×3 mriežku výrezov, dvojnásobné zväčšenie a rotácie o `90°`, `180°` a `270°`. Ak zlyhajú aj tieto pokusy, platný PDF, ZIP alebo obrázok nekončí v koši, ale zostáva v `cacheDir/pending_imports` (limit `10` súborov, max. `7` dní) na automatické opakovanie po `2,5 s`, pri ďalšom štarte alebo na otvorenie cez `FileProvider`. Celú peňaženku bez hesiel ZSSK možno preniesť jedným JSON súborom.

## Now Bar, meškania a GPS kontrola

Pripnutý spoj beží v natívnych Android 16 a 17 Live Updates aj v One UI 9 Now Bar, pričom staršie systémy od Androidu 10 dostávajú kompatibilnú notifikáciu s priebehom. Jednorazový budík `AlarmManager` vie lístok pripnúť sám `15` minút pred odchodom bez toho, aby na pozadí nepretržite bežala nejaká služba, a farebne odlíši dopravcov ZSSK, RegioJet, Leo Express, ČD, ÖBB, MÁV/GYSEV a TREŽ.

Prenos meškania zo zmeškaného vlaku na ďalší prípoj je chyba v logike, pretože prípojný vlak nečaká s posunutým grafikonom celého dňa. Čmeliak drží `segmentDelays` oddelene pre každý vlakový úsek v rozsahu `0` až `240` minút s tlačidlami `-10`, `-5`, `-1`, `+1`, `+5`, `+10` a priamym zadaním čísla. V sekunde príchodu prvého vlaku sa jeho meškanie vynuluje a nasledujúci spoj štartuje s `0` minútami; ak meškanie skráti prestup pod `2` minúty alebo prekryje odchod prípoja, notifikácia ponúkne predvyplnené vyhľadanie náhradného spoja z prestupnej stanice.

Voliteľné sledovanie meškania cez GPS pracuje iba s presnou polohou aj prístupom na pozadí (`ACCESS_FINE_LOCATION` a `ACCESS_BACKGROUND_LOCATION`) a nikdy nebeží počas šetriča batérie. Služba [`ActiveTripService.kt`](app/src/main/java/sk/cmeliak/app/trip/ActiveTripService.kt) používa typ `FOREGROUND_SERVICE_LOCATION`, cez `AlarmManager` prebúdza zariadenie pri ohlásenom príchode aj odchode zastávok vrátane nástupnej stanice, pri zisťovaní polohy drží `PARTIAL_WAKE_LOCK` najviac `25 s` a paralelne sa pýta `GPS_PROVIDER` aj `FUSED_PROVIDER` alebo `NETWORK_PROVIDER` s limitom `20 s`. Používateľ si v nastaveniach nastaví vlastný prah istoty od `20 %` do `95 %` (predvolene `50 %`) aj minimálne meškanie pre upozornenie od `1` do `30` minút (predvolene `4` minúty).

## Mimoriadnosti, e-shop a rozhranie

Hlásenia o výlukách a nehodách sa sťahujú z oddelených RSS zdrojov ZSSK (Mastodon) a ČD (`cd.cz`) s voliteľnými slotmi pre RegioJet, Leo Express, ÖBB alebo vlastný RSS či JSON endpoint. Filter zahodí vnútroštátne české výluky bez presahu na Slovensko a zvyšok pripne k dotknutému spoju alebo lístku, kým vstavaný WebView pre `predaj.zssk.sk` zachytí stiahnuté PDF, obrázky aj ZIP balíky priamo do peňaženky a podporuje lokálne šifrované prihlásenie cez Android Keystore.

Rozhranie ponúka tri vizuálne témy (`Material You`, `AMOLED` s čiernym pozadím `#000000` a `One UI 9`), tri widgety domovskej obrazovky (*Boarding Pass*, *Obľúbená trasa*, *Odchodová tabuľa*) a export jazdy do Samsung Kalendára. Podpora TalkBack, dotykové ciele `48 dp`, škálovanie písma do `200 %` a dvojstĺpcové zobrazenie na tabletoch sú súčasťou každej obrazovky. Pôvodný lístok sa nemení. Editor trasy `Upraviť trasu` skráti zastávky alebo vymení úsek z offline grafikonu výlučne v zobrazení aplikácie, pričom pri zlúčení prekrývajúcich sa lístkov sa otvorí automaticky.

## Lokálny build a vydávanie verzií

Kompilácia vyžaduje `JDK 17` a Android SDK (`compileSdk 36`, `minSdk 29`, Gradle `8.11.1`). Celý projekt pokrýva `41` JVM unit testov v `11` testovacích súboroch.

```bash
./gradlew testDebugUnitTest assembleRelease
```

Číslo zostavenia `versionCode` sa odvodzuje monotónne z časovej značky (`(nowEpochSec - 1_793_000_000) / 10`), vďaka čomu každý novší lokálny aj CI balík hladko aktualizuje ľubovoľnú staršiu inštaláciu bez chyby downgradu. Zjednotený podpisový kľúč sa berie z premenných prostredia `CMELIAK_KEYSTORE_*`, lokálneho súboru `keystore.properties` (vylúčeného v `.gitignore`) alebo z GitHub Secrets (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`) pre `debug` aj `release` variant. Workflow [`.github/workflows/release.yml`](.github/workflows/release.yml) po každom pushnutom tagu `v*` spustí testy, podpíše APK a publikuje GitHub Release s kontrolným súčtom `.sha256`.
