# Vyhľadávanie spojov a grafikony

Čmeliak drží cestovný poriadok ŽSR aj indexované zastávky priamo v pamäti zariadenia. Pri vyhľadávaní sa sieť vôbec nedopytuje.

## Pribalený grafikon GTFS

Pribalený balík [`app/src/main/assets/gtfs.zip`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/assets/gtfs.zip) od spoločnosti `iTranSys, s. r. o.` (verzia `20261211`, platnosť `13. 12. 2026 – 11. 12. 2027`) obsahuje:

- `907` staníc vrátane `706` slovenských bodov s prefixom `56`,
- `2 293` trás a `2 461` spojov,
- `31 296` zastavení dopravcov ZSSK, RegioJet, Leo Express a Leo Express Slovensko.

## Smerovač spojení a obnova dát

Vrstvový algoritmus *Connection Scan Algorithm* v [`CsaRouter.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/gtfs/CsaRouter.kt) počíta priame aj prestupné spojenia nad dátami v RAM za niekoľko milisekúnd.

Pri prístupe k internetu vie aplikácia grafikon obnoviť z otvoreného portálu `data.slovensko.sk`, pričom predvolené blokovanie automatickej aktualizácie na mobilných dátach (`KEY_BLOCK_AUTO_UPDATE_ON_MOBILE_DATA`, predvolene `true`) zabráni nechcenej spotrebe mobilného prenosu. Keď koncom roka vyjde nový grafikon s budúcim dátumom `feed_start_date`, triedy [`GtfsTimetableSet.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/gtfs/GtfsTimetableSet.kt) a [`GtfsRepository.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/gtfs/GtfsRepository.kt) udržia na disku aj v pamäti oba súbory (`gtfs_zsr_current.zip` a `gtfs_zsr_upcoming.zip`) a po nástupe platnosti budúci balík automaticky prepnú na aktívny.

### Voliteľný český železničný grafikon

Pre cezhraničné cesty si môže používateľ v nastaveniach zapnúť stiahnutie českého železničného grafikonu z verejného zrkadla `tangero/jizdni-rady-czech-republic` (predvolene vypnuté). Filtrovanie na železničné trate zabezpečuje [`CzechRailGtfsFilter.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/gtfs/CzechRailGtfsFilter.kt) a zlúčenie s dátami ŽSR rieši [`GtfsGraphMerger.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/gtfs/GtfsGraphMerger.kt), taktiež s podporou dvojice aktuálneho a budúceho grafikonu pri zmene GVD.

## Obrazovka vyhľadávania a filtre

Základná obrazovka drží výber staníc s históriou vyhľadávania ([`StationHistoryStore.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/ui/StationHistoryStore.kt)), kalendár, výber minúty, prepínač odchodu alebo príchodu, prejazdnú stanicu VIA a orientačný výpočet ceny 2. triedy ZSSK v [`ZsskTariffCalculator.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/gtfs/ZsskTariffCalculator.kt). Pri nočnom vyhľadávaní na prelome dňa ponúkne tlačidlo na načítanie neskorších spojov.

| Filter | Povolené hodnoty | Technické správanie |
|---|---|---|
| Maximálny počet prestupov | `0` až `4` | Pri rovnakom čase príchodu vyhráva variant s menším počtom prestupov |
| Čas na prestup | min. `2` až `30 min`, max. `15 min` až `6 hod` | Vrstvy CSA vyradia príliš krátke prestupy aj dlhé nočné čakania |
| Peší prechod | vypnutý alebo `200` až `1 400 m` po `200 m` | Prechody medzi stanicami predpočítava `GtfsLoader.kt` do vzdialenosti `1 400 m` |
| Preprava osôb na vozíku | zapnuté alebo vypnuté | Filtruje podľa stĺpca `wheelchair_accessible` (`1 110` z `2 461` spojov má `1`) |
| Typy spojov | `10` kategórií (`Os`, `R/Zr`, `RR/RRR`, `REX`, `Ex`, `IC`, `SC`, `EC`, `EN`, `Ostatné`) | Ponúka hromadné označenie aj obnovenie predvolených možností |
| Spiatočná cesta | vlastný dátum a čas návratu | Prepína výsledky `Cesta tam` a `Spiatočná cesta` nad zoznamom |

## Cezhraničná mapa, počasie a informácie o staniciach

Geografické vrstvy [`sk_rail_network.json`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/assets/sk_rail_network.json), [`sk_regions.json`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/assets/sk_regions.json) a [`ce_neighbors.json`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/assets/ce_neighbors.json) cez [`RailTrackNetwork.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/geo/RailTrackNetwork.kt) a [`SlovakiaBasemap.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/ui/SlovakiaBasemap.kt) vykresľujú trasy v detaile cesty aj za hranicami Slovenska.

V detaile spojenia sa zobrazuje predpoveď počasia z Open-Meteo aj pre prestoje dlhšie ako `1 h` a prehľad služieb dostupných vo vlaku. Vizuál dopĺňa `33` ilustrácií WebP v [`RouteBannerCatalog.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/ui/RouteBannerCatalog.kt), dáta staníc ŽSR v lokálnej cache s odkazmi na `mapa.zsr.sk` (tlačidlá navigácie na stanicu možno v nastaveniach skryť) a radenie obľúbených trás podľa najbližšej stanice cez `FavoriteRouteOrdering`.
