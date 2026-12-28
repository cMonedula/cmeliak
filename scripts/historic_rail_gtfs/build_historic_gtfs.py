#!/usr/bin/env python3
"""Builds the combined Historic Rail GTFS archive (SK curated catalogs + CZ extracted historic trains).

Outputs:
  - historic_rail_gtfs.zip: standard GTFS CSVs + embedded historic_events.json (all planned/confirmed events)
  - optional standalone historic_events.json
  - optional historic_rail_gtfs_meta.json summary
"""

from __future__ import annotations

import argparse
import csv
import datetime as dt
import hashlib
import io
import json
from pathlib import Path
import re
import sys
import unicodedata
import zipfile


CARRIER_INFO: dict[str, tuple[str, str]] = {
    "historic": ("VVUŽ-ŽMSR", "https://www.zeleznicnemuzeum.sk"),
    "trez": ("Trenčianska elektrická železnica", "https://www.trezka.sk"),
    "chz": ("Čiernohronská železnica", "https://www.chz.sk"),
    "zssk": ("ZSSK", "https://www.zssk.sk"),
    "cd": ("České dráhy", "https://www.cd.cz"),
    "regiojet": ("RegioJet", "https://regiojet.sk"),
    "leoexpress": ("Leo Express", "https://www.leoexpress.com/sk"),
    "arriva": ("ARRIVA vlaky", "https://www.arriva.cz"),
    "oebb": ("ÖBB", "https://www.oebb.at"),
    "mav": ("MÁV-START", "https://jegy.mav.hu"),
    "kzc": ("KŽC Doprava", "https://www.kzc.cz"),
    "jhmd": ("JHMD", "https://www.jhmd.cz"),
    "szd": ("Slezské zemské dráhy", "https://www.osoblazsko.com"),
    "zubacka": ("Zubačka", "https://www.zubacka.cz"),
    "railwaycapital": ("Railway Capital", "https://www.railwaycapital.cz"),
    "vytopnazdice": ("Výtopna Zdice", "https://www.vytopnazdice.cz"),
    "mbmrail": ("MBM rail", "https://www.mbmrail.cz"),
    "cityrail": ("CityRail", "https://www.cityrail.cz"),
    "railsystem": ("Rail system", "https://www.railsystem.cz"),
    "gwtrain": ("GW Train Regio", "https://www.gwtr.cz"),
    "trilex": ("Trilex", "https://www.trilex.cz"),
    "azd": ("AŽD Praha", "https://www.azd.cz"),
    "gepard": ("Gepard Express", "https://www.gepard.com"),
}

STATION_ALIASES: dict[str, list[str]] = {
    "poprad": ["poprad tatry"],
    "poprad tatry": ["poprad tatry"],
    "bratislava": ["bratislava hl st", "bratislava hlavna stanica"],
    "bratislava hl st": ["bratislava hl st", "bratislava hlavna stanica"],
    "bratislava vychod": ["bratislava vychod", "bratislava raca"],
    "zvolen": ["zvolen osob st", "zvolen os st"],
    "zvolen os st": ["zvolen osob st", "zvolen os st"],
    "zvolen osob st": ["zvolen osob st", "zvolen os st"],
    "spisska bela zast": ["spisska bela zastavka", "spisska bela"],
    "spisska bela zastavka": ["spisska bela zastavka", "spisska bela"],
    "dobsinska ladova jaskyna": ["dobsinska ladova jas", "dobsinska ladova jaskyna", "dobs ladova jaskyna"],
    "bratislava nove mesto": ["bratislava n mesto", "bratislava nove mesto"],
    "nove mesto n vahom": ["nove mesto nad vahom", "nove mesto n vahom"],
    "nove mesto nad vahom": ["nove mesto nad vahom", "nove mesto n vahom"],
    "devinska nova ves": ["devinska n ves", "devinska nova ves"],
    "devinska n ves": ["devinska n ves", "devinska nova ves"],
    "harmanec jaskyna": ["harmanec jaskyna"],
    "budapest": ["budapest nyugati pu", "budapest keleti pu", "budapest nyugati", "budapest keleti"],
    "krakow glowny": ["krakow glowny", "krakow"],
    "krynica zdroj": ["krynica zdroj", "krynica"],
    "benesov u prahy": ["benesov u prahy", "benesov"],
    "brno hl n": ["brno hl n", "brno hlavni nadrazi"],
    "olomouc hl n": ["olomouc hl n", "olomouc hlavni nadrazi"],
}

TRACTION_COLORS: dict[str, tuple[str, str]] = {
    "steam": ("1B6B46", "FFF4DC"),
    "diesel": ("8B1E24", "FFF4DC"),
    "electric": ("1E4E79", "FFFFFF"),
    "mixed": ("1B6B46", "FFF4DC"),
}

ALLOWED_FARE_CATEGORIES = {
    "adult",
    "child",
    "student",
    "senior",
    "ztp",
    "reduced",
    "family",
    "free",
    "custom",
}

ALLOWED_FARE_CURRENCIES = {"EUR", "CZK"}


def _parse_non_negative_price(raw: object) -> float | None:
    if raw is None or isinstance(raw, bool):
        return None
    if isinstance(raw, (int, float)):
        val = float(raw)
    else:
        text = str(raw).strip().replace(",", ".")
        if not text:
            return None
        try:
            val = float(text)
        except ValueError:
            return None
    if val < 0:
        return None
    return round(val, 2)


def _normalize_fare(raw_fare: object) -> dict[str, object] | None:
    if not isinstance(raw_fare, dict):
        return None
    currency_raw = str(raw_fare.get("currency") or "EUR").strip().upper()
    currency = currency_raw if currency_raw in ALLOWED_FARE_CURRENCIES else "EUR"
    is_free = bool(raw_fare.get("isFree", False))
    standard_discounts_apply = bool(raw_fare.get("standardDiscountsApply", False))
    note = str(raw_fare.get("note") or "").strip()
    tiers_out: list[dict[str, object]] = []
    raw_tiers = raw_fare.get("tiers")
    if isinstance(raw_tiers, list):
        for raw_tier in raw_tiers:
            if not isinstance(raw_tier, dict):
                continue
            cat_raw = str(raw_tier.get("category") or "custom").strip().lower()
            category = cat_raw if cat_raw in ALLOWED_FARE_CATEGORIES else "custom"
            label = str(raw_tier.get("label") or "").strip()
            price = _parse_non_negative_price(raw_tier.get("price"))
            rt_price = _parse_non_negative_price(raw_tier.get("roundTripPrice"))
            if price is None and rt_price is None and category != "free":
                continue
            tier_obj: dict[str, object] = {"category": category}
            if label:
                tier_obj["label"] = label
            if price is not None:
                tier_obj["price"] = price
            if rt_price is not None:
                tier_obj["roundTripPrice"] = rt_price
            tiers_out.append(tier_obj)

    if not is_free and not tiers_out and not note:
        return None
    out: dict[str, object] = {
        "currency": currency,
        "isFree": is_free,
        "standardDiscountsApply": standard_discounts_apply,
        "note": note,
        "tiers": tiers_out,
    }
    return out

TIME_RE = re.compile(r"^\s*(\d{1,2}):(\d{2})(?::(\d{2}))?\s*$")


def normalize_station_key(raw: str) -> str:
    s = raw.replace("ł", "l").replace("Ł", "L").replace("ß", "ss").strip()
    if not s:
        return ""
    s = unicodedata.normalize("NFD", s.lower())
    s = "".join(c for c in s if unicodedata.category(c) != "Mn")
    s = re.sub(r"\bhl\.\s*st\.?", "hl st", s)
    s = re.sub(r"\bosob\.\s*st\.?", "osob st", s)
    s = re.sub(r"\bos\.\s*st\.?", "os st", s)
    s = re.sub(r"\bhl\.\s*n\.?", "hl n", s)
    s = re.sub(r"\bnad\s+", "n ", s)
    s = re.sub(r"\bn\.\s*", "n ", s)
    s = re.sub(r"\bzast\.\s*", "zastavka ", s)
    s = re.sub(r"\bst\.\s*hr\.?", "", s)
    s = re.sub(r"[^a-z0-9]+", " ", s).strip()
    return s


def slugify_id(raw: str) -> str:
    k = normalize_station_key(raw)
    return k.replace(" ", "_") if k else "stop"


def parse_hhmm_to_sec(raw: str) -> int | None:
    if not raw:
        return None
    m = TIME_RE.match(raw)
    if not m:
        return None
    hh = int(m.group(1))
    mm = int(m.group(2))
    ss = int(m.group(3) or "0")
    if mm >= 60 or ss >= 60 or hh > 48:
        return None
    return hh * 3600 + mm * 60 + ss


def format_gtfs_time(sec: int) -> str:
    sec = max(0, sec)
    return f"{sec // 3600:02d}:{(sec % 3600) // 60:02d}:{sec % 60:02d}"


def _read_csv_from_zip(zf: zipfile.ZipFile, filename: str) -> list[dict[str, str]]:
    if filename not in zf.namelist():
        return []
    with zf.open(filename) as raw:
        text = io.TextIOWrapper(raw, encoding="utf-8-sig", newline="")
        return list(csv.DictReader(text))


class StationResolver:
    """Matches Slovak/Czech stop names to official UIC stop IDs and coordinates."""

    def __init__(self, sk_gtfs_zip: Path | None, coords_seed: Path | None) -> None:
        self.sk_by_key: dict[str, tuple[str, str, float, float]] = {}
        self.sk_by_id: dict[str, tuple[str, float, float]] = {}
        self.seed_by_name: dict[str, tuple[float, float]] = {}
        self.seed_by_uic: dict[str, tuple[float, float]] = {}

        if sk_gtfs_zip is not None and sk_gtfs_zip.exists():
            with zipfile.ZipFile(sk_gtfs_zip) as zf:
                for row in _read_csv_from_zip(zf, "stops.txt"):
                    sid = (row.get("stop_id") or "").strip()
                    name = (row.get("stop_name") or "").strip()
                    if not sid or not name:
                        continue
                    try:
                        lat = float(row.get("stop_lat") or 0.0)
                        lon = float(row.get("stop_lon") or 0.0)
                    except ValueError:
                        lat, lon = 0.0, 0.0
                    self.sk_by_id[sid] = (name, lat, lon)
                    key = normalize_station_key(name)
                    if key:
                        prev = self.sk_by_key.get(key)
                        # Prefer Slovak 56... UIC codes when duplicates share normalized name
                        if prev is None or (sid.startswith("56") and not prev[0].startswith("56")):
                            self.sk_by_key[key] = (sid, name, lat, lon)

        if coords_seed is not None and coords_seed.exists():
            data = json.loads(coords_seed.read_text(encoding="utf-8"))
            for k, v in (data.get("by_uic") or {}).items():
                if isinstance(v, list) and len(v) == 2:
                    self.seed_by_uic[str(k)] = (float(v[0]), float(v[1]))
            for k, v in (data.get("by_name") or {}).items():
                if isinstance(v, list) and len(v) == 2:
                    self.seed_by_name[normalize_station_key(str(k))] = (float(v[0]), float(v[1]))

    def resolve(
        self,
        name: str,
        explicit_stop_id: str = "",
        explicit_lat: float | None = None,
        explicit_lon: float | None = None,
    ) -> tuple[str, str, float, float, bool]:
        """Returns (stop_id, display_name, lat, lon, matched_uic)."""
        cleaned = name.strip()
        if explicit_stop_id and explicit_stop_id in self.sk_by_id:
            sk_name, lat, lon = self.sk_by_id[explicit_stop_id]
            return (
                explicit_stop_id,
                cleaned or sk_name,
                explicit_lat if explicit_lat is not None else lat,
                explicit_lon if explicit_lon is not None else lon,
                True,
            )

        key = normalize_station_key(cleaned)
        candidates = [key]
        if key in STATION_ALIASES:
            candidates.extend(STATION_ALIASES[key])
        if key.startswith("bratislava ") and key.endswith(" hl st"):
            candidates.append("bratislava hl st")
        # Also try replacing "n " <-> "nad " style stripped keys already normalized
        for cand in candidates:
            hit = self.sk_by_key.get(cand)
            if hit is not None:
                sid, _sk_name, lat, lon = hit
                return (
                    sid,
                    cleaned,
                    explicit_lat if explicit_lat is not None else lat,
                    explicit_lon if explicit_lon is not None else lon,
                    True,
                )

        # Fallback: seed coordinates (Czech/border stops) or explicit coords
        lat = explicit_lat if explicit_lat is not None else 0.0
        lon = explicit_lon if explicit_lon is not None else 0.0
        if explicit_lat is None or explicit_lon is None:
            for cand in candidates:
                seed_hit = self.seed_by_name.get(cand)
                if seed_hit is not None:
                    lat, lon = seed_hit
                    break

        synth_id = explicit_stop_id.strip() or f"hist_stop_{slugify_id(cleaned)}"
        return synth_id, cleaned, lat, lon, False


def load_catalogs(catalog_dir: Path) -> list[dict[str, object]]:
    """Loads all cmeliak-historic-catalog JSON entries sorted by first date then ID."""
    entries: list[dict[str, object]] = []
    if not catalog_dir.exists():
        return entries
    for path in sorted(catalog_dir.glob("*.json")):
        if path.name == "index.json":
            continue
        data = json.loads(path.read_text(encoding="utf-8"))
        if not isinstance(data, dict) or data.get("format") != "cmeliak-historic-catalog":
            continue
        default_country = str(data.get("country") or "SK").upper()
        for raw_entry in data.get("entries") or []:
            if not isinstance(raw_entry, dict):
                continue
            entry = dict(raw_entry)
            entry.setdefault("country", default_country)
            entry["_catalogFile"] = path.name
            entries.append(entry)
    entries.sort(key=lambda e: ((e.get("dates") or ["9999-12-31"])[0], str(e.get("id") or "")))
    return entries


def _prefix_id(prefix: str, raw: str) -> str:
    return raw if raw.startswith(prefix) else f"{prefix}{raw}"


def _compress_dates(dates: set[dt.date]) -> tuple[list[int], str, str, list[tuple[str, str]]]:
    if not dates:
        raise ValueError("Empty date set")
    ordered = sorted(dates)
    start_d = ordered[0]
    end_d = ordered[-1]
    start_ymd = start_d.strftime("%Y%m%d")
    end_ymd = end_d.strftime("%Y%m%d")

    weekday_hits = [0] * 7
    weekday_totals = [0] * 7
    cur = start_d
    while cur <= end_d:
        wd = cur.weekday()
        weekday_totals[wd] += 1
        if cur in dates:
            weekday_hits[wd] += 1
        cur += dt.timedelta(days=1)

    bits = [1 if (weekday_totals[wd] > 0 and weekday_hits[wd] * 2 >= weekday_totals[wd]) else 0 for wd in range(7)]
    exceptions: list[tuple[str, str]] = []
    cur = start_d
    while cur <= end_d:
        expected = bits[cur.weekday()] == 1
        actual = cur in dates
        if actual and not expected:
            exceptions.append((cur.strftime("%Y%m%d"), "1"))
        elif expected and not actual:
            exceptions.append((cur.strftime("%Y%m%d"), "2"))
        cur += dt.timedelta(days=1)

    # Prefer explicit exception_type=1 if simpler than a sparse periodic mask
    if len(dates) <= 6 or len(exceptions) > len(dates):
        bits = [0, 0, 0, 0, 0, 0, 0]
        exceptions = [(d.strftime("%Y%m%d"), "1") for d in ordered]
    return bits, start_ymd, end_ymd, exceptions


def build_historic_gtfs(
    catalog_dir: Path,
    sk_gtfs_zip: Path | None,
    coords_seed: Path | None,
    cz_historic_zip: Path | None,
    output_path: Path,
    events_output: Path | None = None,
    meta_output: Path | None = None,
) -> dict[str, object]:
    resolver = StationResolver(sk_gtfs_zip, coords_seed)
    raw_entries = load_catalogs(catalog_dir)

    agencies: dict[str, list[str]] = {}
    stops_map: dict[str, list[str]] = {}
    routes_rows: list[list[str]] = []
    trips_rows: list[list[str]] = []
    stop_times_rows: list[list[str]] = []
    calendar_rows: list[list[str]] = []
    calendar_dates_rows: list[list[str]] = []

    all_dates: list[dt.date] = []
    service_cache: dict[frozenset[dt.date], str] = {}
    sk_confirmed_trips = 0
    sk_planned_events = 0
    route_stops_total = 0
    route_stops_matched_uic = 0
    enriched_events: list[dict[str, object]] = []

    def add_stop(stop_id: str, name: str, lat: float, lon: float) -> None:
        if stop_id not in stops_map:
            stops_map[stop_id] = [stop_id, name, "", f"{lat:.5f}" if lat else "0", f"{lon:.5f}" if lon else "0"]
        elif (stops_map[stop_id][3] == "0" and stops_map[stop_id][4] == "0") and (lat or lon):
            stops_map[stop_id][3] = f"{lat:.5f}"
            stops_map[stop_id][4] = f"{lon:.5f}"

    def register_service(dates: set[dt.date], prefix: str) -> str:
        frozen = frozenset(dates)
        key_id = service_cache.get(frozen)
        if key_id is not None:
            return key_id
        service_id = f"{prefix}SV_{len(service_cache) + 1}"
        service_cache[frozen] = service_id
        bits, s_ymd, e_ymd, exceptions = _compress_dates(dates)
        calendar_rows.append([service_id, *[str(b) for b in bits], s_ymd, e_ymd])
        for ex_ymd, ex_type in exceptions:
            calendar_dates_rows.append([service_id, ex_ymd, ex_type])
        return service_id

    for entry in raw_entries:
        eid = str(entry.get("id") or "").strip()
        title = str(entry.get("title") or "").strip()
        carrier_id = str(entry.get("carrierId") or "historic").strip().lower()
        country = str(entry.get("country") or "SK").upper()
        status = str(entry.get("status") or "planned").strip().lower()
        traction = str(entry.get("traction") or "mixed").strip().lower()
        entry_dates_str = [str(d).strip() for d in (entry.get("dates") or []) if str(d).strip()]
        entry_dates: set[dt.date] = set()
        for ds in entry_dates_str:
            try:
                entry_dates.add(dt.date.fromisoformat(ds))
            except ValueError:
                continue

        resolved_route: list[dict[str, object]] = []
        for raw_name in entry.get("route") or []:
            nm = str(raw_name).strip()
            if not nm:
                continue
            sid, disp, lat, lon, matched = resolver.resolve(nm)
            route_stops_total += 1
            if matched:
                route_stops_matched_uic += 1
            resolved_route.append({
                "name": disp,
                "stopId": sid,
                "lat": round(lat, 5) if lat else 0.0,
                "lon": round(lon, 5) if lon else 0.0,
                "matchedUic": matched,
            })

        trips_in = entry.get("trips") or []
        valid_trips_count = 0

        if isinstance(trips_in, list) and trips_in:
            ag_id = _prefix_id("hist_sk:", carrier_id)
            if ag_id not in agencies:
                ag_name, ag_url = CARRIER_INFO.get(carrier_id, (carrier_id.upper(), "https://www.zeleznicnemuzeum.sk"))
                agencies[ag_id] = [ag_id, ag_name, ag_url, "Europe/Bratislava", "sk"]
            bg_hex, fg_hex = TRACTION_COLORS.get(traction, ("1B6B46", "FFF4DC"))

            for t_idx, tr in enumerate(trips_in, start=1):
                if not isinstance(tr, dict):
                    continue
                t_stops = tr.get("stops") or []
                if not isinstance(t_stops, list) or len(t_stops) < 2:
                    continue
                parsed_stops: list[tuple[str, str, int, int, float, float]] = []
                last_sec = -1
                ok = True
                for s_i, st in enumerate(t_stops):
                    if not isinstance(st, dict):
                        ok = False
                        break
                    s_name = str(st.get("name") or "").strip()
                    if not s_name:
                        ok = False
                        break
                    arr_raw = str(st.get("arr") or "").strip()
                    dep_raw = str(st.get("dep") or "").strip()
                    arr_sec = parse_hhmm_to_sec(arr_raw)
                    dep_sec = parse_hhmm_to_sec(dep_raw)
                    if arr_sec is None and dep_sec is None:
                        ok = False
                        break
                    if arr_sec is None:
                        arr_sec = dep_sec
                    if dep_sec is None:
                        dep_sec = arr_sec
                    assert arr_sec is not None and dep_sec is not None
                    if arr_sec < last_sec and s_i > 0:
                        arr_sec += 86400
                        dep_sec += 86400
                    if dep_sec < arr_sec:
                        dep_sec = arr_sec
                    last_sec = dep_sec
                    exp_lat = float(st["lat"]) if st.get("lat") is not None and st.get("lat") != "" else None
                    exp_lon = float(st["lon"]) if st.get("lon") is not None and st.get("lon") != "" else None
                    sid, disp, lat, lon, _ = resolver.resolve(
                        s_name,
                        explicit_stop_id=str(st.get("stopId") or "").strip(),
                        explicit_lat=exp_lat,
                        explicit_lon=exp_lon,
                    )
                    parsed_stops.append((sid, disp, arr_sec, dep_sec, lat, lon))

                if not ok or len(parsed_stops) < 2:
                    continue

                t_dates: set[dt.date] = set()
                raw_t_dates = tr.get("dates")
                if isinstance(raw_t_dates, list) and raw_t_dates:
                    for ds in raw_t_dates:
                        try:
                            t_dates.add(dt.date.fromisoformat(str(ds).strip()))
                        except ValueError:
                            continue
                else:
                    t_dates = set(entry_dates)
                if not t_dates:
                    continue

                all_dates.extend(t_dates)
                service_id = register_service(t_dates, "hist_sk:")
                train_code = str(tr.get("trainCode") or title[:24]).strip()
                route_id = f"hist_sk:R_{len(routes_rows) + 1}"
                trip_id = f"hist_sk:{eid}__T{t_idx}"
                headsign = str(tr.get("headsign") or parsed_stops[-1][1]).strip()

                routes_rows.append([route_id, ag_id, train_code, title, "2", bg_hex, fg_hex])
                trips_rows.append([route_id, service_id, trip_id, headsign, train_code, "0"])
                for seq, (sid, disp, arr_sec, dep_sec, lat, lon) in enumerate(parsed_stops, start=1):
                    add_stop(sid, disp, lat, lon)
                    stop_times_rows.append([trip_id, format_gtfs_time(arr_sec), format_gtfs_time(dep_sec), sid, str(seq)])
                sk_confirmed_trips += 1
                valid_trips_count += 1

        if valid_trips_count == 0:
            sk_planned_events += 1

        ev_obj: dict[str, object] = {
            "id": eid,
            "title": title,
            "kind": str(entry.get("kind") or "ride"),
            "status": "confirmed" if valid_trips_count > 0 else status,
            "carrierId": carrier_id,
            "country": country,
            "dates": sorted(d.isoformat() for d in entry_dates) if entry_dates else entry_dates_str,
            "route": resolved_route,
            "roundTrip": bool(entry.get("roundTrip", False)),
            "rollingStock": str(entry.get("rollingStock") or ""),
            "traction": traction,
            "organizer": str(entry.get("organizer") or ""),
            "url": str(entry.get("url") or ""),
            "phone": str(entry.get("phone") or ""),
            "note": str(entry.get("note") or ""),
            "timedTripsCount": valid_trips_count,
        }
        normalized_fare = _normalize_fare(entry.get("fare"))
        if normalized_fare is not None:
            ev_obj["fare"] = normalized_fare
        enriched_events.append(ev_obj)

    cz_historic_trips = 0
    if cz_historic_zip is not None and cz_historic_zip.exists():
        with zipfile.ZipFile(cz_historic_zip) as cz_zf:
            for row in _read_csv_from_zip(cz_zf, "agency.txt"):
                orig_id = (row.get("agency_id") or "").strip()
                if not orig_id:
                    continue
                ag_id = _prefix_id("hist_cz:", orig_id)
                agencies[ag_id] = [
                    ag_id,
                    row.get("agency_name") or orig_id,
                    row.get("agency_url") or "https://portal.cisjr.cz",
                    row.get("agency_timezone") or "Europe/Prague",
                    row.get("agency_lang") or "cs",
                ]
            for row in _read_csv_from_zip(cz_zf, "stops.txt"):
                sid = (row.get("stop_id") or "").strip()
                name = (row.get("stop_name") or "").strip()
                if not sid:
                    continue
                try:
                    lat = float(row.get("stop_lat") or 0.0)
                    lon = float(row.get("stop_lon") or 0.0)
                except ValueError:
                    lat, lon = 0.0, 0.0
                # Keep bare UIC stop_id so transfers share stops with SK/CZ GTFS
                add_stop(sid, name, lat, lon)
            for row in _read_csv_from_zip(cz_zf, "routes.txt"):
                routes_rows.append([
                    _prefix_id("hist_cz:", row.get("route_id") or ""),
                    _prefix_id("hist_cz:", row.get("agency_id") or ""),
                    row.get("route_short_name") or "",
                    row.get("route_long_name") or "",
                    row.get("route_type") or "2",
                    row.get("route_color") or "1B6B46",
                    row.get("route_text_color") or "FFFFFF",
                ])
            for row in _read_csv_from_zip(cz_zf, "calendar.txt"):
                s_ymd = (row.get("start_date") or "").strip()
                e_ymd = (row.get("end_date") or "").strip()
                for ymd in (s_ymd, e_ymd):
                    if len(ymd) == 8 and ymd.isdigit():
                        all_dates.append(dt.datetime.strptime(ymd, "%Y%m%d").date())
                calendar_rows.append([
                    _prefix_id("hist_cz:", row.get("service_id") or ""),
                    row.get("monday") or "0",
                    row.get("tuesday") or "0",
                    row.get("wednesday") or "0",
                    row.get("thursday") or "0",
                    row.get("friday") or "0",
                    row.get("saturday") or "0",
                    row.get("sunday") or "0",
                    s_ymd,
                    e_ymd,
                ])
            for row in _read_csv_from_zip(cz_zf, "calendar_dates.txt"):
                ymd = (row.get("date") or "").strip()
                if len(ymd) == 8 and ymd.isdigit():
                    all_dates.append(dt.datetime.strptime(ymd, "%Y%m%d").date())
                calendar_dates_rows.append([
                    _prefix_id("hist_cz:", row.get("service_id") or ""),
                    ymd,
                    row.get("exception_type") or "1",
                ])
            for row in _read_csv_from_zip(cz_zf, "trips.txt"):
                trips_rows.append([
                    _prefix_id("hist_cz:", row.get("route_id") or ""),
                    _prefix_id("hist_cz:", row.get("service_id") or ""),
                    _prefix_id("hist_cz:", row.get("trip_id") or ""),
                    row.get("trip_headsign") or "",
                    row.get("trip_short_name") or "",
                    row.get("wheelchair_accessible") or "0",
                ])
                cz_historic_trips += 1
            for row in _read_csv_from_zip(cz_zf, "stop_times.txt"):
                stop_times_rows.append([
                    _prefix_id("hist_cz:", row.get("trip_id") or ""),
                    row.get("arrival_time") or "00:00:00",
                    row.get("departure_time") or "00:00:00",
                    row.get("stop_id") or "",
                    row.get("stop_sequence") or "1",
                ])

    today = dt.date.today()
    for ev in enriched_events:
        for ds in ev["dates"]:
            try:
                all_dates.append(dt.date.fromisoformat(ds))
            except ValueError:
                continue

    global_start = min(all_dates).strftime("%Y%m%d") if all_dates else today.strftime("%Y%m%d")
    global_end = max(all_dates).strftime("%Y%m%d") if all_dates else today.strftime("%Y%m%d")
    feed_version = f"hist-{today.strftime('%Y%m%d')}"
    generated_at = dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")

    events_payload = {
        "format": "cmeliak-historic-events",
        "schemaVersion": 1,
        "version": feed_version,
        "generatedAtUtc": generated_at,
        "events": enriched_events,
    }
    events_json_bytes = (json.dumps(events_payload, ensure_ascii=False, indent=2) + "\n").encode("utf-8")

    output_path.parent.mkdir(parents=True, exist_ok=True)
    tmp_path = output_path.with_suffix(".zip.tmp")

    def write_csv_entry(zf: zipfile.ZipFile, filename: str, headers: list[str], rows: list[list[str]]) -> None:
        buf = io.StringIO(newline="")
        writer = csv.writer(buf, lineterminator="\n")
        writer.writerow(headers)
        writer.writerows(rows)
        zf.writestr(filename, buf.getvalue().encode("utf-8"))

    agency_rows = [agencies[k] for k in sorted(agencies)]
    stops_rows = [stops_map[k] for k in sorted(stops_map)]

    with zipfile.ZipFile(tmp_path, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as zf:
        write_csv_entry(zf, "agency.txt", ["agency_id", "agency_name", "agency_url", "agency_timezone", "agency_lang"], agency_rows)
        write_csv_entry(zf, "stops.txt", ["stop_id", "stop_name", "stop_desc", "stop_lat", "stop_lon"], stops_rows)
        write_csv_entry(
            zf,
            "routes.txt",
            ["route_id", "agency_id", "route_short_name", "route_long_name", "route_type", "route_color", "route_text_color"],
            routes_rows,
        )
        write_csv_entry(
            zf,
            "trips.txt",
            ["route_id", "service_id", "trip_id", "trip_headsign", "trip_short_name", "wheelchair_accessible"],
            trips_rows,
        )
        write_csv_entry(
            zf,
            "stop_times.txt",
            ["trip_id", "arrival_time", "departure_time", "stop_id", "stop_sequence"],
            stop_times_rows,
        )
        write_csv_entry(
            zf,
            "calendar.txt",
            ["service_id", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday", "start_date", "end_date"],
            calendar_rows,
        )
        write_csv_entry(
            zf,
            "calendar_dates.txt",
            ["service_id", "date", "exception_type"],
            calendar_dates_rows,
        )
        write_csv_entry(
            zf,
            "feed_info.txt",
            ["feed_publisher_name", "feed_publisher_url", "feed_lang", "feed_start_date", "feed_end_date", "feed_version"],
            [[
                "Čmeliak Historic Rail (SK + CZ)",
                "https://github.com/cMonedula/cmeliak",
                "sk",
                global_start,
                global_end,
                feed_version,
            ]],
        )
        zf.writestr("historic_events.json", events_json_bytes)

    tmp_path.replace(output_path)

    if events_output is not None:
        events_output.parent.mkdir(parents=True, exist_ok=True)
        events_output.write_bytes(events_json_bytes)

    sha256 = hashlib.sha256(output_path.read_bytes()).hexdigest()
    stops_with_coords = sum(1 for row in stops_rows if row[3] != "0" or row[4] != "0")

    summary: dict[str, object] = {
        "version": feed_version,
        "generatedAtUtc": generated_at,
        "feedStartDate": global_start,
        "feedEndDate": global_end,
        "skCatalogEventsCount": len(enriched_events),
        "skConfirmedTripsCount": sk_confirmed_trips,
        "skPlannedEventsCount": sk_planned_events,
        "czHistoricTripsCount": cz_historic_trips,
        "totalTripsCount": len(trips_rows),
        "stopsCount": len(stops_rows),
        "stopsWithCoords": stops_with_coords,
        "routeStopsTotal": route_stops_total,
        "routeStopsMatchedUic": route_stops_matched_uic,
        "sizeBytes": output_path.stat().st_size,
        "sha256": sha256,
    }

    if meta_output is not None:
        meta_output.parent.mkdir(parents=True, exist_ok=True)
        meta_output.write_text(json.dumps(summary, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    return summary


def main(argv: list[str] | None = None) -> int:
    repo_root = Path(__file__).resolve().parents[2]
    parser = argparse.ArgumentParser(description="Build combined SK + CZ Historic Rail GTFS ZIP")
    parser.add_argument("--catalog-dir", type=Path, default=repo_root / "historic_timetable")
    parser.add_argument("--sk-gtfs-zip", type=Path, default=repo_root / "app" / "src" / "main" / "assets" / "gtfs.zip")
    parser.add_argument("--coords-seed", type=Path, default=repo_root / "scripts" / "czech_rail_gtfs" / "stop_coords_seed.json")
    parser.add_argument("--cz-historic-zip", type=Path, default=None)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--events-output", type=Path, default=None)
    parser.add_argument("--meta-output", type=Path, default=None)
    args = parser.parse_args(argv)

    summary = build_historic_gtfs(
        catalog_dir=args.catalog_dir,
        sk_gtfs_zip=args.sk_gtfs_zip,
        coords_seed=args.coords_seed,
        cz_historic_zip=args.cz_historic_zip,
        output_path=args.output,
        events_output=args.events_output,
        meta_output=args.meta_output,
    )
    print(
        f"Built {args.output}: skEvents={summary['skCatalogEventsCount']} "
        f"(confirmedTrips={summary['skConfirmedTripsCount']}, planned={summary['skPlannedEventsCount']}), "
        f"czTrips={summary['czHistoricTripsCount']}, totalTrips={summary['totalTripsCount']}, "
        f"routeUicMatch={summary['routeStopsMatchedUic']}/{summary['routeStopsTotal']}, "
        f"size={summary['sizeBytes']} B"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
