# Vyhľadávanie spojov a grafikony

Čmeliak drží cestovný poriadok aj indexované zastávky priamo v pamäti zariadenia. Pri vyhľadávaní sa sieť vôbec nedopytuje.

## Tri nezávislé grafikony

Aplikácia podporuje slovenský, český aj historický grafikon ako nezávislé prepínateľné zdroje. Používateľ tak môže prevádzkovať Čmeliak v režime iba SK, iba ČR, kombinovanom SK + ČR alebo výlučne pre historické jazdy.

### Pribalený slovenský grafikon ŽSR

Pribalený balík [`app/src/main/assets/gtfs.zip`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/assets/gtfs.zip) od spoločnosti `iTranSys, s. r. o.` (verzia `20261211`, platnosť 13. 12. 2026 – 11. 12. 2027) obsahuje 907 staníc (z toho 706 slovenských bodov s prefixom `56`), 2 293 trás, 2 461 spojov a 31 296 zastavení dopravcov ZSSK, RegioJet, Leo Express a Leo Express Slovensko.

### Voliteľný český železničný grafikon

Pre cezhraničné alebo čisto české cesty si možno zapnúť stiahnutie českého železničného grafikonu (`cz-rail-gtfs-data`) generovaného z otvorených dát Správy železnic CIS JŘ. Konverziu na železničný GTFS zabezpečuje [`scripts/czech_rail_gtfs/build_cz_rail_gtfs.py`](https://github.com/cMonedula/cmeliak/blob/main/scripts/czech_rail_gtfs/build_cz_rail_gtfs.py) a spájanie s dátami ŽSR trieda [`GtfsGraphMerger.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/gtfs/GtfsGraphMerger.kt). Pri zapnutí iba českého grafikonu bez slovenského funguje aplikácia samostatne, skryje kartu e-shopu ZSSK a prepne mapu do českej verzie.

### Voliteľný historický grafikon (SK + ČR)

Doplnkový historický grafikon (`historic-rail-gtfs-data`) sa nikdy nepribaľuje do APK, sťahuje sa výlučne na požiadanie. Zostavuje ho skript [`scripts/historic_rail_gtfs/build_historic_gtfs.py`](https://github.com/cMonedula/cmeliak/blob/main/scripts/historic_rail_gtfs/build_historic_gtfs.py) zlúčením slovenských katalógov v [`historic_timetable/`](https://github.com/cMonedula/cmeliak/blob/main/historic_timetable/README.md) (`sk_historic_2026.json`, `sk_historic_2027.json`) a českých historických dopravcov vyčlenených z dát CIS JŘ. Na lokálnu úpravu slovenských katalógov a prípravu podkladu pre Pull Request slúži editor [`templates/historic_timetable_editor.html`](https://github.com/cMonedula/cmeliak/blob/main/templates/historic_timetable_editor.html).

## Smerovač spojení, cache a politika aktualizácií

Vrstvový algoritmus *Connection Scan Algorithm* v [`CsaRouter.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/gtfs/CsaRouter.kt) počíta priame aj prestupné spojenia nad dátami v RAM za niekoľko milisekúnd. [`GtfsRepository.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/gtfs/GtfsRepository.kt) zdieľa načítanú cache (`cachedSet`, `cachedLoadedDate`, `mutex`) v celom procese podľa adresára `filesDir`, takže opakované obrazovky ani widgety grafikon znovu nedekódujú.

Kontrolu platnosti a sťahovanie balíkov riadi 5-stupňová politika `GtfsAutoCheckPolicy`:

- `OFF`: nekontrolovať automaticky,
- `CHECK_WIFI`: kontrolovať iba cez Wi-Fi,
- `CHECK_ANY`: kontrolovať cez Wi-Fi aj mobilné dáta,
- `AUTO_WIFI`: automaticky aktualizovať cez Wi-Fi,
- `AUTO_ANY`: automaticky aktualizovať cez Wi-Fi aj mobilné dáta.

Pri prechode na nový GVD udržia [`GtfsTimetableSet.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/gtfs/GtfsTimetableSet.kt) a `GtfsRepository.kt` na disku oba súbory (aktuálny aj budúci) a po nástupe platnosti prepnú aktívnu verziu. Vypnuté voliteľné grafikony zostávajú uložené v pamäti až do ručného vymazania, pričom vymazať sa dajú iba vo vypnutom stave. Zrušené vyhľadávania pri rýchlej zmene filtrov sa zahadzujú cez `searchJob` a čítač `searchGeneration`.

## Obrazovka vyhľadávania, historické filtre a tarify

Základná obrazovka drží výber staníc s históriou vyhľadávania ([`StationHistoryStore.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/ui/StationHistoryStore.kt)), kalendár, výber minúty, prepínač odchodu alebo príchodu, prejazdnú stanicu VIA, rýchle tlačidlo staničnej tabule (*Tabuľa* je prvá položka rýchleho menu) a orientačný výpočet ceny 2. triedy ZSSK v [`ZsskTariffCalculator.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/gtfs/ZsskTariffCalculator.kt). Pri zapnutom historickom grafikone sa zobrazujú filtre `HistoricFilterMode` (`INCLUDE`, `ONLY`, `EXCLUDE`) a obmedzenie rozsahu dopravcov `HistoricCarrierScope` (`BOTH`, `SK_ONLY`, `CZ_ONLY`). V režime *Len historické* možno hľadať aj bez zadaných staníc, pri prázdnom dni ponúkne aplikácia skok na najbližší historický spoj (`findNearestHistoricDate`) a spolkové cestovné vyhodnocuje [`HistoricFareResolver.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/gtfs/HistoricFareResolver.kt) bez vymýšľania štandardných zliav ZSSK.

| Filter | Povolené hodnoty | Technické správanie |
|---|---|---|
| Maximálny počet prestupov | 0 až 4 | Pri rovnakom čase príchodu vyhráva variant s menším počtom prestupov |
| Čas na prestup | min. 2 až 30 min, max. 15 min až 6 hod | Vrstvy CSA vyradia príliš krátke prestupy aj dlhé nočné čakania |
| Peší prechod | vypnutý alebo 200 až 1 400 m po 200 m | Prechody medzi stanicami predpočítava `GtfsLoader.kt` do vzdialenosti 1 400 m |
| Preprava osôb na vozíku | zapnuté alebo vypnuté | Filtruje podľa stĺpca `wheelchair_accessible` (1 110 z 2 461 spojov ŽSR má hodnotu `1`) |
| Typy spojov | 10 kategórií (`Os`, `R/Zr`, `RR/RRR`, `REX`, `Ex`, `IC`, `SC`, `EC`, `EN`, `Ostatné`) | Ponúka hromadné označenie aj obnovenie predvolených možností |
| Historické vlaky | `Zahrnúť`, `Len historické`, `Vynechať` | Viditeľné iba pri zapnutom historickom grafikone; karty najbližšieho dátumu sa zobrazujú iba pri režime `ONLY` |
| Spiatočná cesta | vlastný dátum a čas návratu | Prepína výsledky *Cesta tam* a *Spiatočná cesta* nad zoznamom |

## Offline železničné mapy, počasie a ilustrácie

Geografické vrstvy [`sk_rail_network.json`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/assets/sk_rail_network.json), [`cz_rail_network.json`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/assets/cz_rail_network.json), `sk_regions.json`, `cz_regions.json`, `sk_country_outline.json` a `ce_neighbors.json` vykresľujú cez [`RailTrackNetwork.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/geo/RailTrackNetwork.kt) a [`SlovakiaBasemap.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/ui/SlovakiaBasemap.kt) reálne železničné koridory v troch režimoch `MapFocusMode` (`SK_ONLY`, `CS_BOTH`, `CZ_ONLY`). Okolité pohraničné trate sa za hranicou aktívnej mapy plynulo strácajú v pásme 28 km (`BackgroundRailFade`) a `computeMapCanvasProjection` prispôsobuje výrez nad prepínacím tlačidlom mapy.

V detaile spojenia sa zobrazuje predpoveď počasia z Open-Meteo aj pre prestoje dlhšie ako 1 h, prehľad služieb vo vlaku, dáta staníc ŽSR v lokálnej cache s odkazmi na `mapa.zsr.sk` a radenie obľúbených trás podľa najbližšej stanice cez `FavoriteRouteOrdering`. Vizuál dopĺňa 38 ilustrácií WebP v [`RouteBannerCatalog.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/ui/RouteBannerCatalog.kt) prísne rozdelených na 32 bežných a 6 historických záberov.
