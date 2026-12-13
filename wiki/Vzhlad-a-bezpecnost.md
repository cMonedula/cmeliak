# Vzhľad, lokalizácia a bezpečnosť

## Rozhranie, widgety a lokalizácia

Aplikácia podporuje prepínanie medzi vizuálnymi témami `Material You`, `AMOLED` a `One UI 9` spolu s úplným slovenským a anglickým prekladom (`localeFilters`: `sk`, `cs`, `en`). Dátumy naprieč rozhraním zjednocuje [`SlovakDateFormat.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/gtfs/SlovakDateFormat.kt) podľa slovenskej typografie.

Súčasťou systému sú tri widgety domovskej obrazovky (*Boarding Pass*, *Obľúbená trasa*, *Odchodová tabuľa*), dlaždica rýchlych nastavení *Čmeliak Lístok*, dynamické skratky v [`AppShortcutsManager.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/system/AppShortcutsManager.kt) a `5` adaptívnych ikon v [`AppIconManager.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/system/AppIconManager.kt) vrátane zimnej vianočnej ikony a sneženia v animácii načítavania od `1. 12.` do konca februára.

## WebView e-shop ZSSK

Karta e-shopu načítava oficiálny portál `predaj.zssk.sk` v štandardnom prehliadači WebView, dá sa v nastaveniach úplne skryť, pri prihlasovaní zobrazuje indikátor načítania, predvypĺňa zvolené parametre cesty ([`ZsskShopPrefill.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/webview/ZsskShopPrefill.kt), [`ZsskPreferencePickers.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/ui/ZsskPreferencePickers.kt)) a umožňuje vymazať vyrovnávaciu pamäť cez [`ZsskWebCacheCleaner.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/webview/ZsskWebCacheCleaner.kt).

## Šifrovanie a ochrana siete

- **Úložisko a heslá:** Lístky, skupiny ciest ([`LocalVaultCipher.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/security/LocalVaultCipher.kt)) aj prihlasovacie údaje do e-shopu ([`ZsskCredentialStore.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/webview/ZsskCredentialStore.kt)) chráni Android Keystore (`AES/GCM/NoPadding`, `256`-bitový kľúč). Heslo ZSSK sa dešifruje až pri prihlásení do formulára a nikdy nevstupuje do JSON záloh.
- **Validácia URI a presmerovaní:** [`SecurityValidators.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/security/SecurityValidators.kt) obmedzuje automatické dopĺňanie aj `CmeliakDownloadBridge` na overené `https` domény `zssk.sk`, blokuje privátne IP adresy a nešifrované `http://` pri presmerovaniach a prijíma len externé `content://` URI mimo vlastného `FileProvider`a.
- **Ochrana manifestu a zostavy:** Manifest nastavuje `android:allowBackup="false"`, `android:usesCleartextTraffic="false"`, neexportovanú `MainActivity`, interný [`CmeliakWidgetActionReceiver.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/system/CmeliakWidgetActionReceiver.kt) a predvolené skrytie trasy na zamknutej obrazovke. Trieda [`BoundedIo.kt`](https://github.com/cMonedula/cmeliak/blob/main/app/src/main/java/sk/cmeliak/app/security/BoundedIo.kt) stráži veľkosť sieťových odpovedí aj dekompresiu ZIP archívov a [`proguard-rules.pro`](https://github.com/cMonedula/cmeliak/blob/main/app/proguard-rules.pro) zapína v release zostavách R8 minifikáciu.
