# Železničný denník a Čmeliak Wrapped

Všetky údaje o cestách sa vyhodnocujú lokálne z lístkov uložených v zariadení a z dobrovoľných súkromných záznamov bez odosielania na externý server.

## Železničný denník

Okno denníka v [`RailStatsSheet.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/ui/RailStatsSheet.kt) ponúka prepínač medzi súhrnom za všetky zaznamenané cesty a súhrnom za práve platný grafikon, vrátane orientačného výpočtu úspory emisií CO2.

## Ročný prehľad Čmeliak Wrapped

Ročné zhrnutie v [`CmeliakWrappedEngine.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/ui/CmeliakWrappedEngine.kt) a [`CmeliakWrappedDialog.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/ui/CmeliakWrappedDialog.kt) sa sprístupňuje vždy od jedného mesiaca pred koncom príslušného grafikonu do jedného mesiaca po jeho skončení.

Prehľad počíta:

- precestované kilometre, čas strávený vo vlaku a čas čakania pri prestupoch,
- prvých päť najčastejších staníc a spojov, najdlhšiu a najkratšiu cestu roka,
- dominantný deň v týždni, mesačný priebeh, najsilnejší mesiac a rekordný deň,
- dennú dobu jázd, najskorší odchod a najneskorší príchod,
- počet navštívených staníc, geografické extrémy, podiel kategórií vlakov, dopravcov a vozňových tried,
- najdlhší prestoj, priemernú rýchlosť, cezhraničné štáty a výdavky v menách `EUR` a `CZK`.

Súkromné štatistiky v [`PersonalStatsStore.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/trip/PersonalStatsStore.kt) sú predvolene vypnuté; až po výslovnom zapnutí používateľom zaznamenávajú dochvíľnosť, kumulatívny aj rekordný čas meškaní, počet budíkov na výstup, odchodové upozornenia a ohrozené prestupy.

## Export grafiky 9:16

Trieda [`CmeliakWrappedExporter.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/ui/CmeliakWrappedExporter.kt) vyrenderuje obrázok `1080 × 1920` PNG s hornou (`250 px`) a spodnou (`270 px`) bezpečnou zónou pre sociálne siete, nakreslí aktívnu ikonu Čmeliaka a dovolí používateľovi vyskladať si najviac `4` bloky v troch farebných témach.
