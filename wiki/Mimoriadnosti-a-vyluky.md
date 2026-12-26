# Mimoriadnosti a plánované výluky

Aplikácia spája živé prevádzkové oznamy s vopred vyhlásenými plánovanými výlukami výhradne z verejných informačných kanálov.

## Podporované zdroje a prepínače krajín

Trieda [`DisruptionRepository.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/trip/DisruptionRepository.kt) načítava konfigurovateľné zdroje:

- **ZSSK (`zssk`):** verejný RSS kanál `mastodon.social/@zssk_mimoriadne.rss`,
- **ŽSR / ZSSK plán výluk (`zsr_planned`):** statický JSON publikovaný do vetvy `planned-closures` tohto repozitára,
- **České dráhy (`cd`):** verejný kanál `cd.cz/rss/omezeni.rss`,
- **Vlastný zdroj (`custom`):** voliteľná verejná HTTPS adresa pre vlastný RSS/XML alebo JSON hook.

V nastaveniach mimoriadností (`DisruptionSettingsSheet.kt`) sa zobrazujú filtre pre **Slovensko** a **Česko**. Ak je zapnutý iba jeden grafikon, zobrazenie sa prispôsobí danej krajine; ak sú zapnuté oba grafikony naraz, používateľ si vie nezávisle prepínať, či ho zaujímajú slovenské, české alebo obe sady oznamov.

## Automatický zber plánovaných výluk

Skript [`scripts/planned_closures/fetch_planned_closures.py`](https://github.com/cMonedula/cmeliak/blob/main/scripts/planned_closures/fetch_planned_closures.py) spúšťa workflow [`.github/workflows/update-planned-closures.yml`](https://github.com/cMonedula/cmeliak/blob/main/.github/workflows/update-planned-closures.yml) každý štvrtok o 16:30 UTC (po zverejnení týždenných výluk ŽSR) a denne o 05:30 UTC, prípadne ručne cez `workflow_dispatch`.

Pipeline vykoná nasledujúce kroky:

1. Stiahne najviac 4 najnovšie týždenné PDF plány povolených výluk z `zsr.sk/sluzby-verejnosti/pre-cestujucich/plan-vyluk/` a ignoruje mesačné, schválené a ročné dokumenty.
2. Pomocou `pdfplumber` odčíta zvislé hranice stĺpcov priamo zo záhlavia strany (`vertical_strategy="explicit"`), zlúči úseky rozdelené výhybňami (`Výh.`) do koncových staníc, odfiltruje technický šum (ŠRT, rozvodne, pochôdzky v tuneli, nákladné stanice), rozbalí skratky účelu (`KRV`, `KRŽZ`, `KRTV`, `Ú TV`) a drobné jednokoľajové práce bez NAD označí príznakom `minorTrackWork: true`.
3. Stiahne tabuľku výluk `#exclusionsTable` z `zssk.sk/vyluky/`, extrahuje dotknuté stanice, vlaky, časové okná, príznak NAD a odrieknutia a očistí text od opakovaných hlavičiek a pätiek formulára.
4. Odstráni duplicitné záznamy ŽSR na rovnakom úseku a v rovnakom čase, ak pre ne už existuje záznam ZSSK s rovnakou alebo vyššou závažnosťou.
5. Ak sa zoznam položiek zmenil oproti existujúcej vetve `planned-closures`, zapíše súbor `planned_closures.json` a publikuje ho bez zásahu do hlavného kódu.

## Prekrytie v detaile trasy

`DisruptionMatcher` a `DisruptionTimelineAnalyzer` párujú aktívne mimoriadnosti podľa čísla vlaku aj podľa dvojice staníc a časového okna (`activeWindows`, `validFromEpochMs`, `validUntilEpochMs`). V rozpise trasy sa dotknuté úseky zvýraznia priamo na línii zastávok a pri predhlásených meškaniach aplikácia ponúkne prevzatie meškania do živej notifikácie.
