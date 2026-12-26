# Železničný denník a Čmeliak Wrapped

Všetky údaje o cestách sa vyhodnocujú lokálne z lístkov uložených v zariadení a z dobrovoľných súkromných záznamov bez odosielania na externý server.

## Železničný denník a Mapa tvojich trás

Okno denníka v [`RailStatsSheet.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/ui/RailStatsSheet.kt) ponúka prepínač medzi súhrnom za všetky zaznamenané cesty a súhrnom za práve platný grafikon. Stĺpcové ukazovatele pre aktuálny grafikon vyjadrujú pomer oproti všetkým zaznamenaným cestám.

Súčasťou denníka je interaktívna **Mapa tvojich trás**, ktorá využíva rovnaký mechanizmus výrezu ako detail cesty (`computeMapCanvasProjection`): predvolene priblíži len na oblasť prejdených trás s tesným odsadením nad prepínacím tlačidlom a umožní prepnúť na celú mapu podľa aktívneho `MapFocusMode` (`SK_ONLY`, `CS_BOTH`, `CZ_ONLY`).

## Ročný prehľad Čmeliak Wrapped

Ročné zhrnutie v [`CmeliakWrappedEngine.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/ui/CmeliakWrappedEngine.kt) a [`CmeliakWrappedDialog.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/ui/CmeliakWrappedDialog.kt) sa sprístupňuje vždy od jedného mesiaca pred koncom príslušného GVD do jedného mesiaca po jeho skončení.

Pri výpočte platia tri pravidlá:

- **Úspora emisií CO₂ (0,145 kg/km):** výpočet `estimateCo2EligibleTicketKm` automaticky vynecháva dopravcov s príznakom `Carrier.excludesFromCo2` (`HISTORIC` / `VVUŽ-ŽMSR` a 9 českých historických dopravcov: `KZC`, `JHMD`, `SZD`, `ZUBACKA`, `RAILWAY_CAPITAL`, `VYTOPNA_ZDICE`, `MBM_RAIL`, `CITY_RAIL`, `RAIL_SYSTEM`). Bežní dopravcovia aj `TREZ` zostávajú zarátaní.
- **Navštívené štáty:** pohraničné stanice (`isBorderPointForVisitedCountries`) sa nezapočítavajú ako samostatná návšteva susedného štátu. Pri načítanom grafe majú prednosť UIC prefixy staníc (`56`, `54`/`cz:`, `81`, `55`, `51`, `22`, `80`, `85`), pri polygónoch `ce_neighbors.json` sa uplatňuje vnútorný odstup 3 000 m (`BORDER_POLYGON_MARGIN_METERS`).
- **Cestovné triedy:** `normalizeTravelClass` zjednocuje pomenovania naprieč dopravcami a jazykmi (napríklad `2.tr.`, `2. třída`, `2. Klasse`, `2nd class`, `II. tr.` do `2. trieda`).

Súkromné štatistiky v [`PersonalStatsStore.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/trip/PersonalStatsStore.kt) sú predvolene vypnuté; až po výslovnom zapnutí zaznamenávajú dochvíľnosť, kumulatívny aj rekordný čas meškaní, počet budíkov na výstup, odchodové upozornenia a ohrozené prestupy a zobrazujú sa len v nastaveniach (`PersonalStatsSheet`).

## Export grafiky 9:16

Trieda [`CmeliakWrappedExporter.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/ui/CmeliakWrappedExporter.kt) vyrenderuje obrázok 1080 × 1920 PNG s hornou (250 px) a spodnou (270 px) bezpečnou zónou pre sociálne siete, nakreslí aktívnu ikonu Čmeliaka a dovolí používateľovi vyskladať si najviac 4 bloky v troch farebných témach.
