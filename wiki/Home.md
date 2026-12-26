# Technická dokumentácia aplikácie Čmeliak

Táto wiki obsahuje technický opis architektúry, formátov dát, bezpečnostných opatrení a postupov zostavenia Android aplikácie **Čmeliak** (`minSdk 29`, `compileSdk 37.1`, `targetSdk 37`, Kotlin 2.5.0 a Jetpack Compose). Stručný prehľad funkcií pre cestujúcich nájdeš v hlavnom súbore [README repozitára](https://github.com/cMonedula/cmeliak#readme).

## Obsah dokumentácie

1. [Vyhľadávanie spojov a grafikony](Vyhladavanie-a-grafikony) – pribalený GTFS balík ŽSR, smerovač CSA, zdieľaná cache, režim iba ČR, voliteľný historický grafikon (SK + ČR), spolkové tarify a mapy.
2. [Lístky, miestenky a oprava kódov](Listky-a-kody) – 1:1 oprava matíc Aztec a QR, 27 dopravcov, spájanie lístkov, záznamy historických jázd bez čiarového kódu (JSON) a šifrované zálohy.
3. [Živé cesty, budíky a meškania](Zive-cesty-budiky-a-meskania) – One UI 9 Now Bar, Android Live Updates, automatické obnovenie po aktualizácii a reštarte, per-segmentové budíky, GPS v popredí a dochádzkové vlaky.
4. [Mimoriadnosti a plánované výluky](Mimoriadnosti-a-vyluky) – verejné RSS zdroje, prepínače krajín SK/ČR, automatický scraper týždenných PDF ŽSR a tabuľky ZSSK, deduplikácia a párovanie s trasou.
5. [Železničný denník a Čmeliak Wrapped](Dennik-a-Wrapped) – interaktívna *Mapa tvojich trás*, ročné metriky, pravidlá pre CO₂, súkromné štatistiky a export 9:16 PNG grafiky.
6. [Vzhľad, lokalizácia a bezpečnosť](Vzhlad-a-bezpecnost) – témy rozhrania, Haze 2.3.0, konfigurovateľné asynchrónne widgety, ikony, e-shop WebView, šifrovanie Android Keystore a licencie.
7. [Lokálny build a vydávanie verzií](Build-a-vydavanie) – zostavenie cez Gradle 9.9.4, 325 JVM a 24 Python testov, podpisovanie a 6 GitHub Actions workflowov.
