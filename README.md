# Čmeliak

Čmeliak je offline-first Android aplikácia (Android 10+, v slovenčine a angličtine) na hľadanie vlakových spojení, ukladanie lístkov a sledovanie jazdy po Slovensku aj v Česku. Celý cestovný poriadok aj zakúpené lístky drží priamo v pamäti telefónu, takže spojenie nájdeš a kód sprievodcovi ukážeš aj v tuneli alebo na trati bez mobilného signálu. Okrem pribaleného slovenského grafikonu ŽSR podporuje voliteľný český železničný grafikon (použiteľný aj samostatne bez slovenského) a voliteľný historický grafikon pre nostalgické jazdy na Slovensku a v Česku.

Inštalačné súbory `.apk` spolu s kontrolnými súčtami `.sha256` nájdeš v sekcii [Releases](../../releases).

## Prečo Čmeliak namiesto oficiálnej aplikácie ZSSK

Oficiálna aplikácia *IDeme vlakom* je postavená okolo online nákupu a živého spojenia so serverom. Čmeliak vznikol ako rýchly nástroj na samotnú cestu vlakom od vyhľadania prestupov po výstup v cieľovej stanici.

| Oblasť | Čmeliak | Oficiálna aplikácia ZSSK |
|---|---|---|
| Hľadanie spojov a zobrazenie lístka | Funguje úplne offline v tuneloch aj bez dát | Často vyžaduje pripojenie a opätovné načítanie |
| Čitateľnosť kódu pri kontrole | Opraví rastrové poškodenie z PDF, vykreslí maticu 1:1 pri 100 % jase | Zobrazuje bežný obrázok bez korekcie poškodenia PDF |
| Viac dopravcov a miestenky | 27 dopravcov (ZSSK, ČD, RegioJet, Arriva, Leo Express, ÖBB, MÁV, regionálni aj historickí dopravcovia), párovanie miesteniek a návrhy na spojenie prestupných lístkov | Iba doklady ZSSK |
| Živá cesta a prestupy | Pripnutie do One UI 9 Now Bar / Live Updates, budík pre každý úsek zvlášť | Nemá trvalý sledovač prestupov ani budíky pred výstupom |
| História a súkromie | Zmrazený archív ciest, denník, Čmeliak Wrapped, bez účtov a reklám | Závislé od konta ZSSK, bez ročného štatistického súhrnu |

Okrem rozdielov v tabuľke prináša aplikácia niekoľko praktických drobností pre každodenné cestovanie:

- **Tri nezávislé grafikony a režim iba ČR:** Pribalený slovenský grafikon ŽSR dopĺňa voliteľný český železničný grafikon z dát Správy železnic (funguje aj samostatne bez slovenského) a voliteľný historický grafikon (SK + ČR, sťahovaný mimo APK). Kontrolu platnosti a sťahovanie riadi 5-stupňové nastavenie, pričom vypnuté grafikony môže aplikácia uchovať v pamäti až do ručného zmazania.
- **Historické a nostalgické vlaky:** Filtre *Zahrnúť / Len / Vynechať historické*, vyhľadávanie bez zadaných staníc, skok na najbližší historický spoj, spolkové cestovné rešpektujúce reálne zľavy klubov, prekliky na dopravcov a ukladanie jázd bez čiarového kódu cez JSON.
- **Offline železničná mapa, tabule odchodov a tarify:** Vektorové vykreslenie trás po reálnych koľajniciach (slovenská, československá aj česká mapa), interaktívna *Mapa tvojich trás* v denníku ciest, staničné tabule odchodov a orientačný výpočet taríf a zliav ZSSK.
- **Viac lístkov na jednu cestu:** Pri otvorení kódov počas prestupovej cesty aplikácia sama predvyberie lístok patriaci k aktuálnemu vlaku, navrhne spojenie nadväzujúcich lístkov a ponúkne priamy preklik na spárovanú miestenku.
- **Výluky priamo v rozvrhu spoja:** Plánované výluky ŽSR a ZSSK aj aktuálne mimoriadnosti (s prepínačmi pre Slovensko a Česko) sa spárujú s konkrétnym vlakom alebo úsekom a zobrazia sa v rozpise zastávok ešte pred odchodom.
- **Predpoveď počasia a poznámka k prestupu:** V detaile cesty vidíš počasie na nástupnej, cieľovej aj prestupnej stanici (ak prestoj presiahne hodinu) a v prípade ohrozeného prestupu rýchle hľadanie náhradného spoja.
- **Prispôsobenie systému a šifrovaná záloha:** Tri vizuálne štýly (*One UI 9*, *Material You*, *AMOLED*), tri konfigurovateľné widgety (nepriehľadnosť 0 – 100 %, rozostrenie pozadia v One UI, úprava trasy alebo stanice, kompaktný režim Boarding Pass), dlaždica rýchlych nastavení, dochádzkové vlaky, výber konkrétnej kalendárovej aplikácie, 5 adaptívnych ikon vrátane zimného motívu a šifrovaná lokálna záloha a obnova údajov bez cloudu.

## Kde má aplikácia limity

Čmeliak zámerne nepoužíva interné systémy dopravcov, z čoho vyplývajú jasné obmedzenia:

- **Žiadna oficiálna živá poloha vlakov z dispečingu ŽSR:** Ak dopravca nezverejní meškanie v oznamoch o mimoriadnostiach, meškanie upravuješ ručne alebo ho aplikácia odhadne iba podľa dobrovoľného GPS priamo v tvojom telefóne.
- **Chýbajúce čísla koľají a nástupíšť:** Otvorený grafikon ŽSR tieto údaje neobsahuje a staničné tabule nemajú verejné API.
- **Žiadny priamy nákup lístka cez natívne API:** Lístky ZSSK kúpiš cez vstavaný prehliadač oficiálneho e-shopu `predaj.zssk.sk` (kartu možno v nastaveniach skryť), zatiaľ čo pri lístkoch ČD a RegioJet aplikácia otvorí príslušnú jazdu v aplikáciách *Můj vlak* alebo *RegioJet*.
- **Bez obsadenosti a aktuálneho radenia vozňov:** Tieto prevádzkové dáta zostávajú len v interných systémoch dopravcov.
- **Fyzický preukaz ISIC pri študentských zľavách:** Sprievodnú kartičku ZSSK si uložíš do aplikácie, ale samotný čip ISIC pre čítanie cez NFC musia cestujúci vo vlaku naďalej predložiť fyzicky.

## Filozofia otvorených dát a súkromia

Čmeliak sa striktne vyhýba neoficiálnemu volaniu súkromných API rozhraní ŽSR, ZSSK, Českých dráh, RegioJetu ani Leo Expressu. Takéto napojenia by zbytočne zaťažovali produkčnú infraštruktúru dopravcov, lámali sa pri každej zmene tokenu alebo ochrany proti botom a zasahovali do ich proprietárnych služieb.

Aplikácia preto stavia výlučne na verejne dostupných zdrojoch a lokálnych dokumentoch:

1. Verejné cestovné poriadky ŽSR vo formáte GTFS z portálu `data.slovensko.sk` a voliteľný český železničný GTFS z otvorených dát Správy železnic CIS JŘ (s 5-stupňovou politikou kontroly a automatických aktualizácií cez Wi-Fi alebo mobilné dáta).
2. Verejné oznamy o mimoriadnostiach (RSS kanály ZSSK a ČD) a verejne publikované plány výluk ŽSR a ZSSK spracované do statického JSON na GitHube.
3. Predpoveď počasia zo služby Open-Meteo a PDF lístky či zákaznícke preukazy, ktoré si do zariadenia uloží sám používateľ.
4. Voliteľný historický grafikon zostavený z ročného prehľadu nostalgických jázd Železničného múzea SR (ŽSR / VVUŽ-ŽMSR), informácií zapojených spolkov (napríklad TREŽ a Tatranská elektrická železnica) a českých historických dopravcov vyčlenených z verejných dát CIS JŘ.

Všetky tvoje lístky, história trás, denník jázd aj prihlasovacie údaje do webového e-shopu zostávajú výhradne v zariadení (šifrované cez Android Keystore), bez telemetrie a bez externých používateľských účtov.

## Inštalácia a technická dokumentácia

Aplikácia vyžaduje Android 10 alebo novší (`minSdk 29`). Zostavené balíky nájdeš v [Releases](../../releases).

Podrobný opis architektúry, algoritmov, opravy matíc lístkov, spracovania výluk, bezpečnosti a návod na lokálne zostavenie bol presunutý do [GitHub Wiki](https://github.com/cMonedula/cmeliak/wiki) (zdrojové stránky sú zároveň uložené v priečinku [wiki/](wiki/Home.md)):

- [Vyhľadávanie spojov a grafikony](wiki/Vyhladavanie-a-grafikony.md)
- [Lístky, miestenky a oprava kódov](wiki/Listky-a-kody.md)
- [Živé cesty, budíky a meškania](wiki/Zive-cesty-budiky-a-meskania.md)
- [Mimoriadnosti a plánované výluky](wiki/Mimoriadnosti-a-vyluky.md)
- [Železničný denník a Čmeliak Wrapped](wiki/Dennik-a-Wrapped.md)
- [Vzhľad, lokalizácia a bezpečnosť](wiki/Vzhlad-a-bezpecnost.md)
- [Lokálny build a vydávanie verzií](wiki/Build-a-vydavanie.md)

## Licencia a autorské práva

- **Zdrojový kód a skripty:** [Apache License 2.0](LICENSE) s povinným uvedením pôvodu podľa [NOTICE](NOTICE) (`Copyright 2026 Zuzana Miadoková`, `https://github.com/cMonedula`). Prevzatie kódu do iných alebo komerčných aplikácií je povolené za podmienky zachovania kreditu projektu Čmeliak a autorky.
- **Historické katalógy (`historic_timetable/`):** `CC BY 4.0` (podrobnosti a zdroje dát ŽMSR / ŽSR, spolkov a CIS JŘ sú v [historic_timetable/README.md](historic_timetable/README.md)).
- **Autorské ilustrácie vlakov, ikony a vizuálna identita Čmeliak:** **Všetky práva vyhradené (All Rights Reserved)** podľa [ASSETS_LICENSE.md](ASSETS_LICENSE.md). Tieto súbory nie sú pod licenciou Apache-2.0 a bez predchádzajúceho písomného súhlasu ich možno šíriť len v oficiálnych vydaniach a v nezmenených zostaveniach z vetvy `main` tohto repozitára.

Projekt vzniká pod ľudským vedením, návrhom a overovaním autorky s podporou AI (LLM) asistenta; všetky zmeny sú pred vydaním kontrolované a testované človekom.

## Poďakovanie

Za touto aplikáciou stojí láska k železnici a jej ľuďom, ktorí aj napriek nepriazni štátu držia Slovensko v pohybe. Ďakujem rušňovodičom a rušňovodičkám, výpravcom a výpravkyniam, vlakvedúcim, majstrom a majsterkám, technikom a techničkám aj všetkým ďalším na trati, v depách a na staniciach, vďaka ktorým má Čmeliak dôvod existovať.
