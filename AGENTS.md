# AGENTS.md

Engineering instructions for coding agents working in `cmeliak` (`sk.cmeliak.app`), an offline-first Android rail companion for Slovakia and cross-border Czech routes.

## Project scope and data policy

The app targets Android 10+ (`minSdk 29`, `compileSdk 37.1`, `targetSdk 37`) using Kotlin `2.5.0`, Android Gradle Plugin `9.5.3` (built-in Kotlin), Gradle `9.9.4`, Java 17, Jetpack Compose BOM `2026.12.00`, Haze `2.3.0` (`haze` + `haze-blur`), ZXing `3.6.0`, and a Gradle Version Catalog (`gradle/libs.versions.toml`). Its resource filter ships `sk`, `cs`, and `en` locales (`app/build.gradle.kts`).

Do not add unofficial or reverse-engineered API clients for ŽSR, ZSSK, České dráhy, RegioJet, or Leo Express. Production features read only public sources or local files provided by the user:

1. ŽSR GTFS feeds from `data.slovensko.sk` and the bundled `app/src/main/assets/gtfs.zip`.
2. Správa železnic CIS JŘ open data converted into a rail-only Czech GTFS release (`cz-rail-gtfs-data`).
3. Public disruption RSS feeds (ZSSK, ČD) and the static `planned_closures.json` feed published on the `planned-closures` branch.
4. Open-Meteo weather forecasts.
5. Local PDFs, images, ZIP archives, and JSON files imported by the user.

All tickets, route archives, rail cards, settings, personal statistics, and web shop credentials remain on the device, encrypted through Android Keystore (`LocalVaultCipher`). Do not add analytics SDKs, remote accounts, or crash telemetry.

## Repository layout

```text
app/src/main/assets/            Bundled offline data (gtfs.zip, sk_rail_network.json, cz_rail_network.json, sk_regions.json, cz_regions.json, sk_country_outline.json, ce_neighbors.json)
app/src/main/java/sk/cmeliak/app/
  MainActivity.kt               Single-task Compose host, configChanges reflow, incoming intent dispatch
  TicketShareActivity.kt        Translucent SEND / SEND_MULTIPLE / VIEW / EXTRA_TEXT trampoline
  geo/                          Offline OSM rail track graph and A* router (RailTrackNetwork.kt)
  gtfs/                         CSA router, GTFS loader/merger, station matching, tariff calculator, ŽSR station info
  security/                     LocalVaultCipher, SecurityValidators, BoundedIo
  system/                       AppIconManager, shortcuts, backup manager, widgets, Quick Settings tile
  tickets/                      Ticket repository, Aztec/QR repairers, PDF/multi-carrier/historic-JSON parsers, vault UI
  trip/                         ActiveTripService, alarms, disruptions, personal stats, carriers, calendar/share helpers
  ui/                           Screens, itinerary dialog, Wrapped engine/dialog/exporter, rail stats, basemap, weather
  ui/theme/                     Theme.kt, OneUiComponents.kt, OneUiGlass.kt
  webview/                      Built-in predaj.zssk.sk WebView wrapper, prefill, encrypted credential store
app/src/main/res/values-sk/     Slovak strings (primary copy)
app/src/main/res/values/        English default strings
app/src/test/                   51 Kotlin unit-test files (304 JUnit tests)
scripts/czech_rail_gtfs/        Python CIS JŘ -> rail-only GTFS converter + unittest suite
scripts/planned_closures/       Python ŽSR/ZSSK planned-closures scraper + unittest suite
scripts/build_cz_map_assets.py  Builds cz_regions.json, sk_country_outline.json, and cz_rail_network.json (with 38 km DE/AT/PL/SK border buffer)
site/                           Static promotional website deployed via GitHub Pages
templates/                      historic_train_template.json and standalone historic_train_builder.html
tools/                          build_sk_rail_network.py (builds sk_rail_network.json from OSM)
wiki/                           Source markdown synced to GitHub Wiki
.github/workflows/              ci.yml, deploy-pages.yml, release.yml, update-czech-gtfs.yml, update-planned-closures.yml
```

There are 88 Kotlin source files in `app/src/main/java` and 51 Kotlin test files in `app/src/test`.

## Build, test, and release commands

Run Gradle commands from `cmeliak/`. On Windows use `.\gradlew.bat`; on Linux or macOS use `./gradlew`.

```powershell
# JVM unit tests (304 tests in 51 files)
.\gradlew.bat :app:testDebugUnitTest --console=plain

# Debug APK (outputs app/build/outputs/apk/debug/app-debug.apk)
.\gradlew.bat :app:assembleDebug --console=plain

# Release APK (minification and resource shrinking enabled)
.\gradlew.bat :app:assembleRelease --console=plain
```

Python scripts have standalone unit tests executed by GitHub Actions:

```bash
python -m unittest scripts/czech_rail_gtfs/test_converter.py -v
python -m unittest scripts/planned_closures/test_parser.py -v
```

### Versioning and signing

`app/build.gradle.kts` computes a monotonic `autoVersionCode` from a 10-second timestamp offset since November 2026 so newer dev or release builds upgrade older installs in place. Override values through `CMELIAK_VERSION_CODE` and `CMELIAK_VERSION_NAME`. Signing reads `keystore.properties` (gitignored) or the environment variables `CMELIAK_KEYSTORE_PATH`, `CMELIAK_KEYSTORE_PASSWORD`, `CMELIAK_KEY_ALIAS`, and `CMELIAK_KEY_PASSWORD`.

Five GitHub Actions workflows automate checks, site deployment, and data:

| Workflow | Trigger | Output |
|---|---|---|
| `ci.yml` | Push or PR to `main` | Runs `testDebugUnitTest` and `assembleDebug` |
| `deploy-pages.yml` | Push to `main` touching `site/` or `templates/`, or manual | Publishes static website and historic train builder to GitHub Pages |
| `release.yml` | Tag `v*` or manual dispatch | Builds signed APK + `.sha256` and creates GitHub Release (prerelease when tag contains `-`) |
| `update-czech-gtfs.yml` | Wednesday and Sunday 04:30 UTC or manual | Validates and uploads `cz_rail_gtfs.zip` to rolling release `cz-rail-gtfs-data` |
| `update-planned-closures.yml` | Thursday 16:30 UTC, daily 05:30 UTC, or manual | Commits `planned_closures.json` to branch `planned-closures` when items change |

## Domain invariants

### GTFS routing and station matching

`CsaRouter` runs offline connection scans across `GtfsTimetableSet` (with Czech rail merged via `GtfsGraphMerger` when enabled). All station lookups route through `StationNameMatcher.canonicalize`, which runs symmetrically on both queries and indexed GTFS stop names. Keep these ordering rules intact:

- Abbreviation expansions (`hl.st.`, `hl.n.`, `os.st.`, `nakl.st.`, `zast.`, `predm.`, `n.` for `nad`, `p.` for `pod`, `n.ves` for `nova ves`, `-n.mesto` for `-nove mesto`) and `DOT_SPACE_REGEX` (`\.\s+` -> `.`) run before `BORDER_MARKER_SUFFIXES` so `Kúty št. hr.` resolves to `Kúty` and `Zvolen nákl. st.` matches `Zvolen nákl.st.`.
- Avoid trailing `\b` after literal dots in Kotlin regexes; end-of-string after `.` does not trigger a word boundary.
- When `RailTrackNetwork` is loaded, compute physical rail lengths with `routeSegmentDistanceMeters` and fall back to Haversine multiplied by `1.25` only when track routing returns `null`.
- Timetable freshness checks follow the 5-level `GtfsAutoCheckPolicy` (`OFF`, `CHECK_WIFI`, `CHECK_ANY`, `AUTO_WIFI`, `AUTO_ANY`) configured in Settings.

### Maps and rendering

- `MapFocusMode` (`SK_ONLY`, `CS_BOTH`, `CZ_ONLY`) derives automatically from enabled Slovak and Czech GTFS feeds and selects regions, country outlines, and merged rail graphs.
- `BackgroundRailFade` fades background OSM tracks smoothly over `BORDER_FADE_KM = 28.0` km outside the active focus border (both `sk_rail_network.json` and `cz_rail_network.json` carry cross-border rail buffers so stubs fade cleanly on all sides).
- `OfflineRouteMapCanvas` passes leg stops through `filterImplausibleStopCoordinates` before routing/viewport calculation and places stop and reference-city labels using measured-rect 4-corner collision avoidance.

### Tickets, barcode repair, and historic train JSON

`TicketBarcodeType` defines `AZTEC`, `QR_CODE`, and `NONE`. Rasterized PDF codes pass through `AztecMatrixRepairer` or `QrMatrixRepairer` before storage. In `TicketVaultScreen.kt`, always gate `decodeMatrix()`, `screenBrightness = 1.0f`, `isForceDarkAllowed = false`, `VectorAztecCanvas`, and pure fullscreen mode behind `ticket.hasBarcode`.

`HistoricTrainJsonParser` handles barcode-free rides in format `"cmeliak-historic-train"` with `schemaVersion = 1` (single object or `"trips": [...]` wrapper, single-leg or `"legs": [...]`, ISO `YYYY-MM-DD` and Slovak `D. M. YYYY` dates, overnight rollover, UTF-8 BOM). Keep these behaviors:

- Store snapshots with `feedVersion = "custom-historic-json"`. `TicketArchiveSnapshotBuilder.shouldFreezeWithGraph` returns `false` for that version so GTFS freezing never overwrites custom historic routes.
- `HistoricTrainJsonParser.enrichWithGraph(ticket, graph, railGraph)` fills missing `(0.0, 0.0)` stop coordinates using corridor-checked `resolveStopForRoute` (120 km corridor limit; 25 km limit when stripping trailing qualifiers like `depo`, `výhrevňa`, `zast.`). It calculates distance via `RailTrackGraph` when available, preserves explicit user-supplied `distanceKm`, self-heals legacy baked partial-coordinate distances, and never writes a distance while either endpoint remains unresolved.
- `TicketRepository.freezeTicketsWithGraphSync` and `freezeTicketsWithTimetableSet` load `RailTrackNetwork.load(appContext)` lazily (only when at least one ticket satisfies `needsGraphEnrichment`) and pass it to `enrichWithGraph`.
- `OpenDocument` launchers for ticket import (`MainActivity.kt`, `TicketVaultScreen.kt`) must include `"application/octet-stream"` and `"*/*"` alongside `"application/pdf"`, `"image/*"`, `"application/json"`, and `"text/plain"`. Android and Samsung My Files otherwise grey out downloaded `.json` files.
- `TicketShareActivity` handles `ACTION_SEND`, `ACTION_SEND_MULTIPLE`, `ACTION_VIEW` (with `CATEGORY_BROWSABLE`), and raw `Intent.EXTRA_TEXT` only when `HistoricTrainJsonParser.isHistoricTrainJsonBytes` returns `true`.
- When re-importing an existing barcode-free ticket in `TicketRepository.saveBarcodeFreeTickets`, emit `UNCHANGED_VERIFIED` if nothing changed and pass non-empty `changedFields` with `UPDATED_WITH_DIFFS` so the snackbar never prints empty parentheses.
- Ticket expiry (`StoredTicket.isExpired()`, `ResolvedTripGroup.isExpired()`) uses `resolveScheduledArrivalEpochMillis` plus a 45-minute grace window (`SCHEDULED_ARRIVAL_ARCHIVE_GRACE_MS`) rather than raw 24-hour ticket validity, while keeping Now Bar-pinned trips out of Archive.
- Merge suggestions (`detectMergeSuggestion`) match hub station names with `StationNameMatcher.stationNamesMatch`, prioritize active trips over archived ones, allow non-adjacent pairs within 18 hours, and reject overlaps exceeding 30 minutes.

### Carriers

`CarrierLauncher.kt` defines `ZSSK`, `REGIOJET`, `LEO_EXPRESS`, `CD`, `ARRIVA`, `OEBB`, `MAV`, `TREZ`, and `HISTORIC`.

- `Carrier.ARRIVA` uses `id = "arriva"`, `shortLabel = "Arriva"`, turquoise-teal `#008278` (distinct from ČD blue `#0077C8`), and `webUrl = "https://www.arriva.cz"`. Match `"arriva"` before `čd` and the `cz:` fallback in `Carrier.detect`.
- `Carrier.HISTORIC` keeps `id = "historic"` for backward compatibility, displays `shortLabel = "VVUŽ-ŽMSR"`, and matches aliases `vvuz-zmsr`, `vvuž-žmsr`, `zmsr`, `žmsr`, and `železničné múzeum`.
- In `Carrier.detect`, lowercase `rj ` indicates Railjet (ČD or ÖBB), whereas uppercase `RJ ` indicates RegioJet. Do not collapse case before checking that prefix.

### Live trip notification, Now Bar, and alarms

`ActiveTripService` renders Android 16+ `Notification.ProgressStyle` Live Updates and falls back to `NotificationCompat.Builder` on API 29 through 35.

- Do not alter `ProgressStyle.Segment` or `ProgressStyle.Point` colors. Now Bar accent choices (`NowBarAccentMode`: `SYSTEM_PRIMARY`, `SYSTEM_SECONDARY`, `CARRIER`, `CMELIAK_ICON`) apply strictly through `.setColor(resolvedAccentColor)` without calling `setColorized(true)`.
- The notification is swipe-resistant: `deleteIntent` fires `ACTION_NOTIFICATION_DISMISSED`, throttled by `evaluateSwipeRestore`. Framework `Notification.Builder` on API 36+ does not expose `setSilent(boolean)`, so use `setGroup(SILENT_REPOST_GROUP_KEY)` with `setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)` there, and keep `setSilent(true)` on the API 29 through 35 `NotificationCompat.Builder` path.
- Persisted restorable trips auto-restore via `ACTION_RESTORE_PERSISTED` on `ACTION_MY_PACKAGE_REPLACED` and `ACTION_BOOT_COMPLETED` (using `SPECIAL_USE`-only FGS from background broadcasts for Android 15+ safety) as well as inside `MainViewModel.syncActiveTripNotificationState()`.
- Departure reminders and alight alarms in `TripAlarmReceiver` apply per route segment, not only to the first and last leg.
- In `RouteItineraryDialog.kt`, layovers at or above `BREAK_THRESHOLD_MINUTES` (`90` minutes) and return-trip pairs are classified as breaks (`prestávka`), not transfers (`prestoj`).

### Widgets

- `CmeliakWidgetConfigActivity` configures background theme, opacity (0–100 % in 25 % steps, One UI backdrop blur and true-black 100 % dark mode, plain alpha on Material themes), route/station overrides, and Boarding Pass options (hide carrier button, enlarged code button, icon-only bottom buttons).
- Widget taps deep-link directly to the relevant tab and prefilled route/station via `PendingTabRequest` and `MainViewModel.applyPendingWidgetNavigation`.

### Statistics, Wrapped, and CO₂ accounting

Timetable periods (`WrappedPeriod`) follow GVD years running from the second Sunday of December to the day before the next change. Wrapped opens one month before a GVD ends and closes one month after it ends.

Personal tracking metrics (`PersonalStatsStore`) stay out of `RailStatsSheet`. `CmeliakWrappedDialog` shows only the opt-in toggle and privacy explanation; recorded counters live in Settings (`PersonalStatsSheet`).

Three calculation rules apply to `CmeliakWrappedEngine` and `RailStatsSheet`:

1. CO₂ savings (`0.145 kg/km`) silently exclude only `Carrier.HISTORIC` (`VVUŽ-ŽMSR`) tickets and legs via `CmeliakWrappedEngine.estimateCo2EligibleTicketKm`. Rides under `ZSSK`, `ČD`, `Arriva`, `TREŽ`, `ÖBB`, `MÁV`, `RegioJet`, and `Leo Express` stay included. Do not add UI footnotes or hide the CO₂ readout when it equals `0.0 kg`.
2. `visitedCountries` skips border-crossing stops (`isBorderPointForVisitedCountries`, covering `StationNameMatcher` Slovak border stops, explicit `isBorderPoint` flags, frontier name markers, and known foreign crossings such as `Český Těšín`, `Dětmarovice`, `Dolní Lutyně`, `Mosty u Jablunkova`, `Břeclav`, `Kittsee`, `Marchegg`, `Komárno`, `Skalité`). When a GTFS graph is loaded, UIC `stop.id` prefixes (`56`, `54`/`cz:`, `81`, `55`, `51`, `22`, `80`, `85`) take priority over polygon matching. Polygon lookups against `ce_neighbors.json` require a `3_000.0` m interior margin (`BORDER_POLYGON_MARGIN_METERS`) so simplified borders do not add spillover countries.
3. Travel-class breakdowns pass through `CmeliakWrappedEngine.normalizeTravelClass` (matching `2.tr.`, `2. trieda`, `2. třída`, `2.tř.`, `2. Klasse`, `2nd class`, `2. osztály`, `II. tr.` into `2. trieda`, and equivalents for 1st, 3rd, and commercial classes).

## UI, localization, and writing rules

`AppUiStyle` defines three styles in `Theme.kt`: `ONE_UI`, `MATERIAL_YOU`, and `MATERIAL_AMOLED`. One UI surfaces use Haze 2 backdrop blur (`dev.chrisbanes.haze:haze:2.3.0` and `haze-blur:2.3.0`). Verify foreground/background contrast across both light and dark modes whenever editing cards, badges, gradients, or exported Wrapped posters.

`MainActivity` declares `android:resizeableActivity="true"` and handles `orientation|screenSize|smallestScreenSize|screenLayout|uiMode|density|fontScale|keyboard|keyboardHidden|navigation` via `configChanges` so window resizing and theme switches reflow without resetting state. Keep `locale` and `layoutDirection` out of `configChanges`, and keep active tab and modal flags in `rememberSaveable`.

Inside Compose `FlowRow` groups containing compact chips (such as `DisruptionsFeedSheet.kt`), do not use the clickable `Surface(onClick = ...)` overload; Material 3 enforces a `48.dp` minimum touch-target height that misaligns wrapped rows. Use `Surface` with `Modifier.clip(...).clickable { ... }`.

Keep `app/src/main/res/values-sk/strings.xml` and `app/src/main/res/values/strings.xml` in sync for every new user-facing string. Slovak UI copy, release notes, and documentation follow STN 01 6910:2023 and PSP 2013: Slovak quotation marks `„...“`, spaces around `–` in ranges and before units/`%`/`€`, no emdash characters (`U+2014`), no exclamation marks, and no bohemisms (use `ak` instead of `pokiaľ`, `ide o` instead of `jedná sa`).

`templates/historic_train_builder.html` must stay a single self-contained UTF-8 file with zero external `http://` or `https://` `<script>` or `<link>` references. Any change to `HistoricTrainJsonParser` schema or carrier labels must be mirrored there and checked with Node.js plus `HistoricTrainJsonParserTest.builderHtmlIsSelfContainedAndMatchesSchema`.

## Security and privacy guardrails

Route external URLs, download hosts, imported URIs, and decoded matrix dimensions through `SecurityValidators`. Bound all stream reads with `BoundedIo`. Encrypt persistent ticket, card, credential, and route-archive files with `LocalVaultCipher`.

Never commit real personal data into source files, unit tests, fixtures, templates, wiki pages, or release notes. Check every fixture for real passenger names, ticket numbers (`TČ`), customer card IDs, account numbers, transaction codes, signing keystores, and personal home routes before staging commits.
