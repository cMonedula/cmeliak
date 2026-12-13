# Živé cesty, budíky a meškania

## Now Bar a živá notifikácia

Pripnutý spoj beží ako živá notifikácia v systémoch Android 16 a 17 Live Updates aj v Samsung One UI 9 Now Bar. Staršie systémy od Androidu 10 dostávajú trvalú systémovú notifikáciu s odpočtom a priebehom cesty.

Jednorazové budíky pred výstupom aj upozornenia pred odchodom sa ukladajú perzistentne cez [`ActiveAlarmsSheet.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/ui/ActiveAlarmsSheet.kt) pre každý úsek cesty vrátane prestupov, takže prežijú aj reštart aplikácie. Obrazovka ponúka prehľad presného času spustenia jednotlivých upozornení a ich hromadné alebo jednotlivé zrušenie; v nastaveniach možno skryť riadkové tlačidlá budíkov v rozpise trasy.

## Práca s meškaniami

Meškania sa uchovávajú v štruktúre `segmentDelays` v rozsahu `0` až `240` minút s krokmi `−10`, `−5`, `−1`, `+1`, `+5`, `+10` min alebo zadaním presného čísla. Pri príchode prvého vlaku sa jeho meškanie vynuluje, ďalší spoj štartuje s `0` minútami a skrátenie prestupu pod `2` minúty ponúkne vyhľadanie náhradného spojenia. Ak má vlak zaznamenané meškanie, živá notifikácia naďalej prepočítava čas do najbližšej stanice aj aktiváciu výstupového budíka.

## Sledovanie polohy cez GPS v popredí

Automatické odhadovanie meškania vyžaduje iba oprávnenie polohy v popredí (`ACCESS_FINE_LOCATION` a `FOREGROUND_SERVICE_LOCATION`, bez `ACCESS_BACKGROUND_LOCATION`). Služba [`ActiveTripService.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/trip/ActiveTripService.kt):

- budí sa cez `AlarmManager` iba počas aktívnej pripnutej cesty,
- drží `PARTIAL_WAKE_LOCK` najviac `25 s`,
- dopytuje `GPS_PROVIDER`, `FUSED_PROVIDER` alebo `NETWORK_PROVIDER` s časovým limitom `20 s`.

Používateľ si môže upraviť prah minimálnej istoty (`20 %` až `95 %`, predvolene `50 %`) aj minimálne meškanie (`1` až `30 min`, predvolene `4 min`). Pre zariadenia so silnou optimalizáciou batérie (napríklad Xiaomi/HyperOS) je v [`BatteryReliabilityHelper.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/trip/BatteryReliabilityHelper.kt) vstavaný sprievodca povolením presných budíkov a výnimiek batérie.

## Dochádzkové vlaky a kalendár

Pravidelné dochádzkové vlaky spravuje [`CommuterTrainStore.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/trip/CommuterTrainStore.kt) s podporou dní v týždni a opakovaných upozornení pred odchodom. Export cesty do kalendára v [`CalendarExporter.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/trip/CalendarExporter.kt) pri viacerých nainštalovaných kalendárových aplikáciách zobrazí dialóg výberu s možnosťou zapamätať si uprednostnenú aplikáciu.
