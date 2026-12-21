(function () {
  "use strict";

  const REPO_OWNER = "cMonedula";
  const REPO_NAME = "cmeliak";
  const RELEASES_PAGE_URL = `https://github.com/${REPO_OWNER}/${REPO_NAME}/releases`;
  const RELEASES_API_URL = `https://api.github.com/repos/${REPO_OWNER}/${REPO_NAME}/releases?per_page=1`;

  const TRANSLATIONS = {
    sk: {
      pageTitle: "Čmeliak · Offline vlakový spoločník",
      "nav.aria": "Hlavná navigácia",
      "nav.screenshots": "Ukážky",
      "nav.features": "Funkcie",
      "nav.historic": "Historické vlaky",
      "hero.iconAlt": "Ikona aplikácie Čmeliak",
      "hero.chipAndroid": "Android 10+",
      "hero.chipOffline": "Offline ŽSR + SŽ",
      "hero.chipLang": "SK / EN",
      "hero.title": "Vlakový spoločník bez signálu",
      "hero.lead": "Hľadaj spojenia po Slovensku aj Česku, ukladaj lístky s opravou kódov pre čítačky sprievodcov a sleduj prestupy priamo v Now Bar bez účtov a reklám.",
      "hero.download": "Stiahnuť APK",
      "hero.allReleases": "Všetky vydania",
      "hero.metaLoading": "Zisťujem najnovšie vydanie na GitHube…",
      "hero.metaFallback": "Najnovšie APK súbory a kontrolné súčty SHA-256 nájdeš na GitHub Releases.",
      "screenshots.title": "Ukážky aplikácie",
      "screenshots.note": "Vektorové ukážky rozhrania One UI 9 s ukážkovými dátami, ktoré sa prispôsobujú svetlému aj tmavému režimu.",
      "screenshots.tabsAria": "Výber obrazovky",
      "screenshots.tabSearch": "Vyhľadávanie",
      "screenshots.tabRoute": "Detail cesty",
      "screenshots.tabTicket": "Doklad a kód",
      "screenshots.tabNowbar": "Živý Now Bar",
      "screenshots.tabWrapped": "Wrapped",
      "screenshots.capSearchTitle": "Vyhľadávanie spojov",
      "screenshots.capSearchDesc": "Rýchle offline hľadanie prestupov v grafikone ŽSR a voliteľnom českom SŽ.",
      "screenshots.capRouteTitle": "Detail cesty s bannerom",
      "screenshots.capRouteDesc": "Vektorové ilustrácie podľa ročného obdobia a vlaku, výluky aj počasie priamo v trase.",
      "screenshots.capTicketTitle": "Doklad a oprava kódu",
      "screenshots.capTicketDesc": "Ostré zobrazenie QR a Aztec kódov pre ZSSK, ČD a RegioJet pri plnom jase.",
      "screenshots.capNowbarTitle": "Živá jazda v Now Bar",
      "screenshots.capNowbarDesc": "Stála notifikácia s priebehom trasy, prestupmi, budíkmi a nastaviteľným akcentom.",
      "screenshots.capWrappedTitle": "Čmeliak Wrapped",
      "screenshots.capWrappedDesc": "Osobný súhrn kilometrov, dopravcov a najčastejších tratí s exportom grafiky.",
      "tr.searchTitle": "Spoje",
      "tr.from": "Odkiaľ",
      "tr.to": "Kam",
      "tr.searchDate": "po 21. 12.",
      "tr.departFrom": "Odchod od",
      "tr.via": "Cez",
      "tr.studentDisc": "€ Študent / 50 %",
      "tr.foundCount": "Nájdené spoje (10)",
      "tr.perfOffline": "⚡ 185 ms • offline",
      "tr.loadEarlier": "Načítať skoršie spoje",
      "tr.dur1": "1 h 43 min • priamy",
      "tr.dur2": "2 h 28 min • priamy",
      "tr.dur3": "1 h 48 min • priamy",
      "tr.price1": "~4,63 € • 200 km",
      "tr.price2": "~4,65 € • 201 km",
      "tr.navRoutes": "Spoje",
      "tr.navTickets": "Lístky",
      "tr.routeDate": "29. 12. 2026",
      "tr.doklad": "Doklad",
      "tr.exitAlarm": "Budík výstup",
      "tr.departAlert": "Upozornenie odchod",
      "tr.share": "Zdieľať",
      "tr.connections": "Spojenia",
      "tr.leg1Meta": "54 km • 2. trieda",
      "tr.leg2Meta": "21 km • 2. trieda",
      "tr.transfer5": "Prestup 5 minút",
      "tr.tripSchedule": "ROZPIS CESTY",
      "tr.showPass": "Zobraziť preukaz 1234567",
      "tr.seat": "Miesto",
      "tr.validFrom": "Platnosť od",
      "tr.validTo": "Platnosť do",
      "tr.trains": "Vlaky",
      "tr.class": "Trieda",
      "tr.classVal": "2.tr.",
      "tr.price": "Cena",
      "tr.priceFree": "Bezplatne (0,00 €)",
      "tr.lockDate": "po 21. 12.",
      "tr.nowbarSub": "Ďalšia o 5 min (14:40) • cieľ Zvolen",
      "tr.endTrip": "Ukončiť",
      "tr.wrDistLbl": "PRECESTOVANÉ KILOMETRE",
      "tr.wrTrips": "35 ciest",
      "tr.wrStations": "15 staníc",
      "tr.wrSpeed": "58 km/h priemer",
      "tr.wrTimeLbl": "ČAS STRÁVENÝ NA CESTÁCH",
      "tr.wrBadge": "RANNÉ VTÁČA",
      "tr.wrOnTrain": "Vo vlaku: 80 h 50 min",
      "tr.wrWaiting": "Čakaním: 25 h 57 min",
      "tr.wrTopStations": "TOP 3 STANÍC",
      "tr.wrTopTrains": "TOP 3 SPOJOV",
      "tr.wrMapPill": "Slovensko, Česko • 15 staníc",
      "tr.wrLongest": "NAJDLHŠIA CESTA",
      "tr.wrLongestMeta": "445 km • 5 h 12 min",
      "tr.wrShortest": "NAJKRATŠIA CESTA",
      "tr.wrTopDay": "NAJČASTEJŠÍ DEŇ",
      "tr.wrSunday": "Nedeľa",
      "tr.dMo": "Po",
      "tr.dTu": "Ut",
      "tr.dWe": "St",
      "tr.dTh": "Št",
      "tr.dFr": "Pi",
      "tr.dSa": "So",
      "tr.dSu": "Ne",
      "tr.storyDate": "nedeľa 13. decembra",
      "tr.storyCaption": "Nový grafikon · 4 648 km po koľajniciach",
      "tr.storyActivity": "Aktivita",
      "tr.storyShare": "Zdieľať",
      "tr.storyHighlight": "Do výberu",
      "tr.storyMore": "Viac",
      "features.title": "Kľúčové funkcie",
      "features.offlineTitle": "Offline grafikony SK a CZ",
      "features.offlineDesc": "Cestovný poriadok ŽSR aj voliteľný český GTFS sú uložené priamo v telefóne. Spoje vyhľadáš v tuneloch aj bez mobilných dát.",
      "features.codesTitle": "Oprava kódov z PDF",
      "features.codesDesc": "Doklady ZSSK, Českých dráh a RegioJetu drží na jednom mieste. Poškodené rastrové kódy zrekonštruuje a vykreslí v pomere 1:1 pri plnom jase.",
      "features.liveTitle": "Živá cesta a Now Bar",
      "features.liveDesc": "Pripnutá notifikácia sleduje najbližšiu zastávku, prestupy a meškanie v One UI 9 Now Bar. Každý úsek môže mať vlastný budík pred výstupom.",
      "features.disruptionsTitle": "Výluky a mimoriadnosti",
      "features.disruptionsDesc": "Verejné oznamy ZSSK, ČD a plány výluk ŽSR sa automaticky priradia ku konkrétnym vlakom a zobrazia sa priamo v detaile spoja.",
      "features.wrappedTitle": "Denník jázd a Wrapped",
      "features.wrappedDesc": "Archív uchováva zmrazenú trasu každého lístka bez ohľadu na zmenu grafikonu. Zo zaznamenaných jázd počíta štatistiky, krajiny aj exportovateľný súhrn.",
      "features.privacyTitle": "Súkromie bez účtov a reklám",
      "features.privacyDesc": "Aplikácia nevyžaduje registráciu a neobsahuje telemetriu ani reklamy. Lístky a história ostávajú v zariadení šifrované cez Android Keystore.",
      "historic.imgAlt": "Ilustrácia historického Okuliarnika 753 na kamennom moste",
      "historic.badge": "VVUŽ-ŽMSR · JSON bez kódu",
      "historic.title": "Editor historických vlakov",
      "historic.desc": "Jazdy parných a historických vlakov bez elektronického kódu si vyskladáš v samostatnom offline editore. Výsledný súbor JSON otvoríš priamo v Čmeliakovi, ktorý podľa grafikonu doplní trasu, chýbajúce súradnice a presnú vzdialenosť do štatistík bez započítania CO₂.",
      "historic.openBuilder": "Otvoriť editor",
      "historic.template": "Stiahnuť šablónu JSON",
      "footer.copy": "Čmeliak používa verejné železničné dáta a lokálne dokumenty bez telemetrie.",
      "footer.aria": "Externé odkazy",
      "footer.releases": "Vydania",
      "footer.historic": "Historické vlaky",
      langSwitchAria: "Switch language to English",
      themeSwitchAriaLight: "Prepnúť na svetlý režim",
      themeSwitchAriaDark: "Prepnúť na tmavý režim",
      downloadVersionPrefix: "Stiahnuť",
      releaseLabel: "Aktuálne vydanie",
      checksumLabel: "Kontrolný súčet SHA-256"
    },
    en: {
      pageTitle: "Čmeliak · Offline train companion",
      "nav.aria": "Main navigation",
      "nav.screenshots": "Screenshots",
      "nav.features": "Features",
      "nav.historic": "Historic trains",
      "hero.iconAlt": "Čmeliak app icon",
      "hero.chipAndroid": "Android 10+",
      "hero.chipOffline": "Offline ŽSR + SŽ",
      "hero.chipLang": "SK / EN",
      "hero.title": "Train companion without signal",
      "hero.lead": "Search routes across Slovakia and Czechia, store tickets with repaired barcodes for conductor scanners, and track transfers in Now Bar with no accounts or ads.",
      "hero.download": "Download APK",
      "hero.allReleases": "All releases",
      "hero.metaLoading": "Checking latest GitHub release…",
      "hero.metaFallback": "Find the latest APK packages and SHA-256 checksums on GitHub Releases.",
      "screenshots.title": "App previews",
      "screenshots.note": "Vector previews of the One UI 9 interface with sample data that adapt to both light and dark themes.",
      "screenshots.tabsAria": "Select screen",
      "screenshots.tabSearch": "Search",
      "screenshots.tabRoute": "Route detail",
      "screenshots.tabTicket": "Ticket code",
      "screenshots.tabNowbar": "Live Now Bar",
      "screenshots.tabWrapped": "Wrapped",
      "screenshots.capSearchTitle": "Offline route search",
      "screenshots.capSearchDesc": "Fast offline transfer lookup across the Slovak ŽSR timetable and optional Czech SŽ feed.",
      "screenshots.capRouteTitle": "Route detail with banner",
      "screenshots.capRouteDesc": "Vector illustrations matched to season and train tier, planned closures, and weather along the trip.",
      "screenshots.capTicketTitle": "Ticket and code repair",
      "screenshots.capTicketDesc": "Crisp 1:1 QR and Aztec rendering for ZSSK, ČD, and RegioJet at full brightness.",
      "screenshots.capNowbarTitle": "Live journey in Now Bar",
      "screenshots.capNowbarDesc": "Persistent notification with route progress, transfers, alighting alarms, and custom accent color.",
      "screenshots.capWrappedTitle": "Čmeliak Wrapped",
      "screenshots.capWrappedDesc": "Personal summary of distance, carriers, and frequent lines with exportable share graphics.",
      "tr.searchTitle": "Routes",
      "tr.from": "From",
      "tr.to": "To",
      "tr.searchDate": "Mon 21 Dec",
      "tr.departFrom": "Depart",
      "tr.via": "Via",
      "tr.studentDisc": "€ Student / 50%",
      "tr.foundCount": "Found (10)",
      "tr.perfOffline": "⚡ 185 ms • offline",
      "tr.loadEarlier": "Load earlier trains",
      "tr.dur1": "1 h 43 min • direct",
      "tr.dur2": "2 h 28 min • direct",
      "tr.dur3": "1 h 48 min • direct",
      "tr.price1": "~4.63 € • 200 km",
      "tr.price2": "~4.65 € • 201 km",
      "tr.navRoutes": "Routes",
      "tr.navTickets": "Tickets",
      "tr.routeDate": "29 Dec 2026",
      "tr.doklad": "Ticket",
      "tr.exitAlarm": "Exit alarm",
      "tr.departAlert": "Depart alert",
      "tr.share": "Share",
      "tr.connections": "Connections",
      "tr.leg1Meta": "54 km • 2nd class",
      "tr.leg2Meta": "21 km • 2nd class",
      "tr.transfer5": "Transfer 5 min",
      "tr.tripSchedule": "TRIP SCHEDULE",
      "tr.showPass": "Show pass 1234567",
      "tr.seat": "Seat",
      "tr.validFrom": "Valid from",
      "tr.validTo": "Valid until",
      "tr.trains": "Trains",
      "tr.class": "Class",
      "tr.classVal": "2nd",
      "tr.price": "Price",
      "tr.priceFree": "Free (0.00 €)",
      "tr.lockDate": "Mon 21 Dec",
      "tr.nowbarSub": "Next in 5 min (14:40) • dest. Zvolen",
      "tr.endTrip": "End",
      "tr.wrDistLbl": "DISTANCE TRAVELED",
      "tr.wrTrips": "35 trips",
      "tr.wrStations": "15 stations",
      "tr.wrSpeed": "58 km/h avg",
      "tr.wrTimeLbl": "TIME SPENT TRAVELING",
      "tr.wrBadge": "EARLY BIRD",
      "tr.wrOnTrain": "On train: 80 h 50 min",
      "tr.wrWaiting": "Waiting: 25 h 57 min",
      "tr.wrTopStations": "TOP 3 STATIONS",
      "tr.wrTopTrains": "TOP 3 TRAINS",
      "tr.wrMapPill": "Slovakia, Czechia • 15 stations",
      "tr.wrLongest": "LONGEST TRIP",
      "tr.wrLongestMeta": "445 km • 5 h 12 min",
      "tr.wrShortest": "SHORTEST TRIP",
      "tr.wrTopDay": "TOP DAY",
      "tr.wrSunday": "Sunday",
      "tr.dMo": "Mo",
      "tr.dTu": "Tu",
      "tr.dWe": "We",
      "tr.dTh": "Th",
      "tr.dFr": "Fr",
      "tr.dSa": "Sa",
      "tr.dSu": "Su",
      "tr.storyDate": "Sunday, Dec 13",
      "tr.storyCaption": "New timetable · 4,648 km by rail",
      "tr.storyActivity": "Activity",
      "tr.storyShare": "Share",
      "tr.storyHighlight": "Highlight",
      "tr.storyMore": "More",
      "features.title": "Key features",
      "features.offlineTitle": "Offline SK and CZ timetables",
      "features.offlineDesc": "The ŽSR timetable and optional Czech GTFS feed stay on the device. Route lookup works in tunnels and without mobile data.",
      "features.codesTitle": "PDF barcode repair",
      "features.codesDesc": "Keeps ZSSK, ČD, and RegioJet tickets in one place. Reconstructs rasterized PDF codes and renders them 1:1 at full screen brightness.",
      "features.liveTitle": "Live journey and Now Bar",
      "features.liveDesc": "A persistent notification tracks the next stop, transfers, and delay in One UI 9 Now Bar. Each leg can carry its own alighting alarm.",
      "features.disruptionsTitle": "Closures and disruptions",
      "features.disruptionsDesc": "Public ZSSK and ČD disruption feeds plus ŽSR planned closures match against specific trains inside the route detail.",
      "features.wrappedTitle": "Travel log and Wrapped",
      "features.wrappedDesc": "Each ticket keeps a frozen snapshot of its route across timetable updates. Recorded trips feed stats, visited countries, and an exportable summary.",
      "features.privacyTitle": "No accounts, no ads",
      "features.privacyDesc": "No registration, no telemetry, and no advertising. Tickets and history stay encrypted on the device using Android Keystore.",
      "historic.imgAlt": "Illustration of a historic Class 753 Okuliarnik locomotive on a stone bridge",
      "historic.badge": "VVUŽ-ŽMSR · Barcode-free JSON",
      "historic.title": "Historic train builder",
      "historic.desc": "Assemble steam and heritage rides without an electronic barcode in a standalone offline editor. Import the JSON into Čmeliak to enrich stops, coordinates, and track distance while excluding heritage rides from CO₂ savings.",
      "historic.openBuilder": "Open builder",
      "historic.template": "Download JSON template",
      "footer.copy": "Čmeliak uses public railway feeds and local documents without telemetry.",
      "footer.aria": "External links",
      "footer.releases": "Releases",
      "footer.historic": "Historic trains",
      langSwitchAria: "Prepnúť jazyk na slovenčinu",
      themeSwitchAriaLight: "Switch to light theme",
      themeSwitchAriaDark: "Switch to dark theme",
      downloadVersionPrefix: "Download",
      releaseLabel: "Latest release",
      checksumLabel: "SHA-256 checksum"
    }
  };

  let currentLang = document.documentElement.getAttribute("lang") === "en" ? "en" : "sk";
  let currentTheme = document.documentElement.getAttribute("data-theme") === "dark" ? "dark" : "light";
  let latestRelease = null;
  let releaseFailed = false;

  const langBtn = document.getElementById("lang-toggle");
  const themeBtn = document.getElementById("theme-toggle");
  const metaThemeColor = document.getElementById("meta-theme-color");
  const downloadBtn = document.getElementById("apk-download-btn");
  const releaseMetaEl = document.getElementById("apk-release-meta");
  const pills = Array.from(document.querySelectorAll(".filter-pill"));
  const phoneCards = Array.from(document.querySelectorAll(".phone-card"));

  function formatMb(bytes, lang) {
    const mb = bytes / (1024 * 1024);
    const fixed = mb.toFixed(1);
    return lang === "sk" ? `${fixed.replace(".", ",")} MB` : `${fixed} MB`;
  }

  function renderReleaseMeta() {
    if (!releaseMetaEl || !downloadBtn) return;
    const t = TRANSLATIONS[currentLang];
    const btnSpan = downloadBtn.querySelector("span");

    if (latestRelease && latestRelease.apkUrl) {
      downloadBtn.href = latestRelease.apkUrl;
      if (btnSpan) {
        btnSpan.textContent = `${t.downloadVersionPrefix} ${latestRelease.tag}`;
      }
      releaseMetaEl.textContent = "";
      const parts = [t.releaseLabel + ": " + latestRelease.tag];
      if (latestRelease.apkSize > 0) {
        parts.push(formatMb(latestRelease.apkSize, currentLang));
      }
      releaseMetaEl.appendChild(document.createTextNode(parts.join(" · ")));
      if (latestRelease.shaUrl) {
        releaseMetaEl.appendChild(document.createTextNode(" · "));
        const shaLink = document.createElement("a");
        shaLink.href = latestRelease.shaUrl;
        shaLink.textContent = t.checksumLabel;
        releaseMetaEl.appendChild(shaLink);
      }
      return;
    }

    downloadBtn.href = RELEASES_PAGE_URL;
    if (btnSpan) btnSpan.textContent = t["hero.download"];
    releaseMetaEl.textContent = releaseFailed ? t["hero.metaFallback"] : t["hero.metaLoading"];
  }

  function applyTheme(theme, persist) {
    currentTheme = theme === "dark" ? "dark" : "light";
    document.documentElement.setAttribute("data-theme", currentTheme);
    if (metaThemeColor) {
      metaThemeColor.setAttribute("content", currentTheme === "dark" ? "#010102" : "#F1F1F3");
    }
    const t = TRANSLATIONS[currentLang];
    if (themeBtn) {
      themeBtn.setAttribute(
        "aria-label",
        currentTheme === "dark" ? t.themeSwitchAriaLight : t.themeSwitchAriaDark
      );
    }
    if (persist) {
      try {
        localStorage.setItem("cmeliak_theme", currentTheme);
      } catch (e) {}
    }
  }

  function applyLanguage(lang, persist) {
    currentLang = lang === "en" ? "en" : "sk";
    document.documentElement.setAttribute("lang", currentLang);
    const t = TRANSLATIONS[currentLang];
    document.title = t.pageTitle;

    document.querySelectorAll("[data-i18n]").forEach((el) => {
      const key = el.getAttribute("data-i18n");
      if (key && Object.prototype.hasOwnProperty.call(t, key)) {
        el.textContent = t[key];
      }
    });

    document.querySelectorAll("[data-i18n-aria]").forEach((el) => {
      const key = el.getAttribute("data-i18n-aria");
      if (key && Object.prototype.hasOwnProperty.call(t, key)) {
        el.setAttribute("aria-label", t[key]);
      }
    });

    document.querySelectorAll("[data-i18n-alt]").forEach((el) => {
      const key = el.getAttribute("data-i18n-alt");
      if (key && Object.prototype.hasOwnProperty.call(t, key)) {
        el.setAttribute("alt", t[key]);
      }
    });

    if (langBtn) {
      langBtn.textContent = currentLang === "sk" ? "EN" : "SK";
      langBtn.setAttribute("aria-label", t.langSwitchAria);
    }

    applyTheme(currentTheme, false);
    renderReleaseMeta();

    if (persist) {
      try {
        localStorage.setItem("cmeliak_lang", currentLang);
      } catch (e) {}
    }
  }

  function bindScreenTabs() {
    pills.forEach((pill) => {
      pill.addEventListener("click", () => {
        const target = pill.getAttribute("data-screen-target");
        pills.forEach((p) => {
          const active = p === pill;
          p.classList.toggle("is-active", active);
          p.setAttribute("aria-selected", active ? "true" : "false");
        });
        phoneCards.forEach((card) => {
          const match = card.getAttribute("data-screen-id") === target;
          card.classList.toggle("is-focused", match);
          if (match) {
            card.scrollIntoView({ behavior: "smooth", inline: "center", block: "nearest" });
          }
        });
      });
    });
  }

  async function loadLatestRelease() {
    try {
      const response = await fetch(RELEASES_API_URL, {
        headers: { Accept: "application/vnd.github+json" }
      });
      if (!response.ok) {
        releaseFailed = true;
        renderReleaseMeta();
        return;
      }
      const releases = await response.json();
      const first = Array.isArray(releases) ? releases[0] : null;
      if (!first || !Array.isArray(first.assets)) {
        releaseFailed = true;
        renderReleaseMeta();
        return;
      }
      const apkAsset = first.assets.find(
        (asset) => typeof asset.name === "string" && asset.name.endsWith(".apk")
      );
      const shaAsset = first.assets.find(
        (asset) => typeof asset.name === "string" && asset.name.endsWith(".sha256")
      );
      if (!apkAsset || !apkAsset.browser_download_url) {
        releaseFailed = true;
        renderReleaseMeta();
        return;
      }
      latestRelease = {
        tag: first.tag_name || "",
        apkUrl: apkAsset.browser_download_url,
        apkSize: typeof apkAsset.size === "number" ? apkAsset.size : 0,
        shaUrl: shaAsset && shaAsset.browser_download_url ? shaAsset.browser_download_url : null
      };
      renderReleaseMeta();
    } catch (err) {
      releaseFailed = true;
      renderReleaseMeta();
    }
  }

  if (langBtn) {
    langBtn.addEventListener("click", () => {
      applyLanguage(currentLang === "sk" ? "en" : "sk", true);
    });
  }

  if (themeBtn) {
    themeBtn.addEventListener("click", () => {
      applyTheme(currentTheme === "dark" ? "light" : "dark", true);
    });
  }

  bindScreenTabs();
  applyLanguage(currentLang, false);
  loadLatestRelease();
})();
