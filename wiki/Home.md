# Technická dokumentácia aplikácie Čmeliak

Táto wiki obsahuje technický opis architektúry, formátov dát, bezpečnostných opatrení a postupov zostavenia Android aplikácie **Čmeliak** (`minSdk 29`, `compileSdk 36`, Kotlin a Jetpack Compose). Stručný prehľad funkcií pre cestujúcich nájdeš v hlavnom súbore [README repozitára](https://github.com/cMonedula/cmeliak#readme).

## Obsah dokumentácie

1. [Vyhľadávanie spojov a grafikony](Vyhladavanie-a-grafikony) – pribalený GTFS balík ŽSR, vrstvový smerovač CSA, duálne grafikony, voliteľný český železničný grafikon, mapa a tarify.
2. [Lístky, miestenky a oprava kódov](Listky-a-kody) – 1:1 oprava matíc Aztec a QR, parser pre ZSSK, ČD a RegioJet, zmrazené archívne trasy a zákaznícke preukazy.
3. [Živé cesty, budíky a meškania](Zive-cesty-budiky-a-meskania) – One UI 9 Now Bar, Android Live Updates, per-segmentové budíky, sledovanie polohy cez GPS v popredí, dochádzkové vlaky a kalendár.
4. [Mimoriadnosti a plánované výluky](Mimoriadnosti-a-vyluky) – verejné RSS zdroje, automatický scraper týždenných PDF ŽSR a tabuľky ZSSK, deduplikácia a párovanie s trasou.
5. [Železničný denník a Čmeliak Wrapped](Dennik-a-Wrapped) – výpočet ročných metrík, súkromné štatistiky a export 9:16 PNG grafiky pre sociálne siete.
6. [Vzhľad, lokalizácia a bezpečnosť](Vzhlad-a-bezpecnost) – témy rozhrania, widgety, ikony, e-shop WebView, šifrovanie Android Keystore a ochrana siete.
7. [Lokálny build a vydávanie verzií](Build-a-vydavanie) – zostavenie cez Gradle, jednotkové testy JVM aj Pythonu, podpisovanie a GitHub Release workflow.
