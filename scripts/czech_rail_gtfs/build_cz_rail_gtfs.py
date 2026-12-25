#!/usr/bin/env python3
"""Converts official Správa železnic (CIS JŘ) CZPTT XML archives into a rail-only GTFS ZIP.

Data source: https://portal.cisjr.cz/pub/draha/celostatni/szdc/
Follows SŽ IS KADR v1.04 sector code tables (TrainActivity, TrainType, TrafficType,
and CommercialTrafficType) so GTFS routes/trips carry real train categories and operational
train numbers (e.g. EC 220, R 889, Sp 2090, Os 6246, RJ 1045, LE 1251).
"""

from __future__ import annotations

import argparse
from collections import defaultdict
from concurrent.futures import ThreadPoolExecutor, as_completed
import csv
from dataclasses import dataclass
import datetime as dt
import gzip
import hashlib
import io
import json
from pathlib import Path
import re
import sys
import time
import unicodedata
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET
import zipfile


BASE_CISJR_URL = "https://portal.cisjr.cz/pub/draha/celostatni/szdc/"
USER_AGENT = "Cmeliak-CZ-GTFS-Builder/1.0 (+https://github.com/cMonedula/cmeliak)"

# SŽ IS KADR v1.04 section 2.7 — CommercialTrafficType
COMMERCIAL_TRAFFIC_TYPE: dict[str, str] = {
    "50": "EC",
    "63": "IC",
    "69": "Ex",
    "70": "EN",
    "84": "Os",
    "94": "SC",
    "122": "Sp",
    "157": "R",
    "209": "rj",
    "9000": "Rx",
    "9001": "TLX",
    "9002": "TL",
    "9003": "LE",
    "9004": "RJ",
    "9005": "AEx",
    "9006": "NJ",
    "9007": "LET",
    "9010": "ES",
}

# SŽ IS KADR v1.04 section 2.5 — TrafficType (fallback when CommercialTrafficType is empty)
TRAFFIC_TYPE_FALLBACK: dict[str, str] = {
    "11": "Os",
    "C1": "Ex",
    "C2": "R",
    "C3": "Sp",
}

# Non-passenger / non-public TrafficType codes in section 2.5 (Sv, freight, service, NAD placeholders)
EXCLUDED_TRAFFIC_TYPES: set[str] = {
    "C4", "C5", "C6", "C7", "C8", "C9", "CA", "CB", "32", "33"
}

# Commercial boarding/alighting activity code in SŽ IS KADR section 2.3
PASSENGER_STOP_ACTIVITY = "0001"

CATEGORY_COLORS: dict[str, tuple[str, str]] = {
    "EC": ("0055A4", "FFFFFF"),
    "IC": ("0055A4", "FFFFFF"),
    "SC": ("0055A4", "FFFFFF"),
    "rj": ("0055A4", "FFFFFF"),
    "EN": ("1A237E", "FFFFFF"),
    "NJ": ("1A237E", "FFFFFF"),
    "ES": ("1A237E", "FFFFFF"),
    "Ex": ("C62828", "FFFFFF"),
    "R": ("C62828", "FFFFFF"),
    "Rx": ("C62828", "FFFFFF"),
    "AEx": ("00838F", "FFFFFF"),
    "Sp": ("0277BD", "FFFFFF"),
    "Os": ("2E7D32", "FFFFFF"),
    "TL": ("2E7D32", "FFFFFF"),
    "TLX": ("0277BD", "FFFFFF"),
    "RJ": ("F5B400", "1A1A1A"),
    "LE": ("1F1F1F", "FFFFFF"),
    "LET": ("1F1F1F", "FFFFFF"),
}

# UIC RICS / SŽ ResponsibleRU carrier mapping observed across CIS JŘ feeds
AGENCY_BY_RU: dict[str, tuple[str, str]] = {
    "1154": ("České dráhy, a.s.", "https://www.cd.cz"),
    "1156": ("Železničná spoločnosť Slovensko, a.s.", "https://www.zssk.sk"),
    "1181": ("ÖBB-Personenverkehr AG", "https://www.oebb.at"),
    "1251": ("PKP Intercity S.A.", "https://www.intercity.pl"),
    "2480": ("DB Fernverkehr AG", "https://www.bahn.de"),
    "2580": ("DB Regio AG", "https://www.bahn.de"),
    "3164": ("Agilis / DB Regio", "https://www.agilis.de"),
    "3189": ("ARRIVA vlaky s.r.o.", "https://www.arriva.cz"),
    "3207": ("Zubačka", "https://www.zubacka.cz"),
    "3230": ("Die Länderbahn GmbH DLB", "https://www.laenderbahn.com"),
    "3246": ("RegioJet a.s.", "https://www.regiojet.cz"),
    "3252": ("GW Train Regio a.s.", "https://www.gwtr.cz"),
    "3265": ("Rail system, s.r.o.", "https://www.railsystem.cz"),
    "3288": ("GW Train Regio a.s.", "https://www.gwtr.cz"),
    "3332": ("KŽC Doprava, s.r.o.", "https://www.kzc.cz"),
    "3366": ("Slezské zemské dráhy, o.p.s.", "https://www.osoblazsko.com"),
    "3407": ("CityRail, a.s.", "https://www.cityrail.cz"),
    "3559": ("AŽD Praha s.r.o.", "https://www.azd.cz"),
    "3616": ("Leo Express Global a.s.", "https://www.leoexpress.com"),
    "3642": ("Railway Capital a.s.", "https://www.railwaycapital.cz"),
    "3644": ("Slezské zemské dráhy, o.p.s.", "https://www.osoblazsko.com"),
    "3725": ("Leo Express Tenders s.r.o.", "https://www.leoexpress.com"),
    "3736": ("Die Länderbahn CZ s.r.o.", "https://www.trilex.cz"),
    "3752": ("Die Länderbahn CZ s.r.o.", "https://www.trilex.cz"),
    "3807": ("Výtopna Zdice", "https://www.vytopnazdice.cz"),
    "3825": ("Jindřichohradecké místní dráhy, a.s.", "https://www.jhmd.cz"),
    "3896": ("European Sleeper", "https://www.europeansleeper.eu"),
    "3924": ("MBM rail s.r.o.", "https://www.mbmrail.cz"),
    "3949": ("Gepard Express SE", "https://www.gepard.com"),
    "3963": ("Koleje Śląskie Sp. z o.o.", "https://www.kolejeslaskie.pl"),
    "3990": ("RegioJet a.s.", "https://www.regiojet.cz"),
    "5135": ("Slezské zemské dráhy, o.p.s.", "https://www.osoblazsko.com"),
    "5148": ("České dráhy / Erzgebirgsbahn", "https://www.cd.cz"),
    "5258": ("Zubačka", "https://www.zubacka.cz"),
    "U6JR": ("České dráhy / alex", "https://www.cd.cz"),
}

# UIC RICS codes of Czech historic / nostalgic operators extracted into historic_rail_gtfs.zip.
# KŽC (3332) regular PID line S34 is excluded from extraction and stays in the regular CZ GTFS.
HISTORIC_CZ_RU_CODES: set[str] = {
    "3207",  # Zubačka
    "3265",  # Rail system
    "3332",  # KŽC Doprava (excluding regular PID S34)
    "3366",  # Slezské zemské dráhy
    "3407",  # CityRail (Kroměřížská dráha / Tovačovka)
    "3642",  # Railway Capital
    "3644",  # Slezské zemské dráhy
    "3807",  # Výtopna Zdice
    "3825",  # Jindřichohradecké místní dráhy
    "3924",  # MBM rail
    "5135",  # Slezské zemské dráhy
    "5258",  # Zubačka
}

S34_STOP_SUBSTRINGS: tuple[str, ...] = (
    "masaryk",
    "praha hl n",
    "vysocan",
    "rajska zahrada",
    "satalic",
    "kbely",
    "cakovic",
)

COUNTRY_UIC_PREFIX: dict[str, str] = {
    "CZ": "54",
    "SK": "56",
    "DE": "80",
    "AT": "81",
    "PL": "51",
    "HU": "55",
    "UA": "22",
}

MULTI_SPACE_RE = re.compile(r"\s+")


@dataclass(frozen=True)
class StopPoint:
    uic_id: str
    name: str
    arr_sec: int
    dep_sec: int


@dataclass
class ParsedTrain:
    pa_key: str
    creation_ts: str
    ru_code: str
    category: str
    train_number: str
    train_name: str
    stops: list[StopPoint]
    active_dates: set[dt.date]


def is_kzc_pid_s34(train: ParsedTrain) -> bool:
    """Returns True for KŽC Doprava regular Prague suburban line S34 (stays in regular CZ GTFS)."""
    if train.ru_code != "3332":
        return False
    if train.train_name and re.search(r"\bS\s*34\b", train.train_name, re.IGNORECASE):
        return True
    if len(train.stops) < 2:
        return False
    norm_stops = [normalize_name_basic(st.name) for st in train.stops]
    has_cakovic = any("cakovic" in ns for ns in norm_stops)
    if not has_cakovic:
        return False
    return all(any(tok in ns for tok in S34_STOP_SUBSTRINGS) for ns in norm_stops)


def is_historic_cz_train(train: ParsedTrain) -> bool:
    """Returns True if the train belongs to a Czech historic/nostalgic operator (except KŽC S34)."""
    return train.ru_code in HISTORIC_CZ_RU_CODES and not is_kzc_pid_s34(train)


def split_regular_and_historic(trains: list[ParsedTrain]) -> tuple[list[ParsedTrain], list[ParsedTrain]]:
    """Splits parsed SŽ trains into (regular_trains, historic_trains)."""
    regular: list[ParsedTrain] = []
    historic: list[ParsedTrain] = []
    for tr in trains:
        if is_historic_cz_train(tr):
            historic.append(tr)
        else:
            regular.append(tr)
    return regular, historic


def normalize_name_basic(s: str) -> str:
    s = s.replace("ł", "l").replace("Ł", "L").replace("ß", "ss")
    s = unicodedata.normalize("NFD", s.lower())
    s = "".join(c for c in s if unicodedata.category(c) != "Mn")
    return re.sub(r"[^a-z0-9]+", " ", s).strip()


def clean_stop_name(raw: str) -> str:
    s = MULTI_SPACE_RE.sub(" ", raw.strip())
    if not s:
        return s
    s = re.sub(r"\bhl\.\s*n\.", "hl.n.", s)
    s = re.sub(r"\bos\.\s*n\.", "os.n.", s)
    s = re.sub(r"\bhor\.\s*n\.", "hor.n.", s)
    s = re.sub(r"\bdol\.\s*n\.", "dol.n.", s)
    s = re.sub(r"\bMasaryk\.\s*n\.", "Masaryk.n.", s)
    s = re.sub(r"\bHradec Král\.(?=\s|$)", "Hradec Králové", s)
    return MULTI_SPACE_RE.sub(" ", s).strip()


def parse_hms_seconds(raw_time: str, offset_days: int) -> int | None:
    if not raw_time:
        return None
    m = re.match(r"^\s*(\d{1,2}):(\d{2}):(\d{2})", raw_time)
    if not m:
        return None
    hh, mm, ss = int(m.group(1)), int(m.group(2)), int(m.group(3))
    return (hh * 3600 + mm * 60 + ss) + (offset_days * 86400)


def format_gtfs_seconds(sec: int) -> str:
    if sec < 0:
        sec = 0
    hh = sec // 3600
    mm = (sec % 3600) // 60
    ss = sec % 60
    return f"{hh:02d}:{mm:02d}:{ss:02d}"


def parse_bitmap_dates(cal_el: ET.Element | None) -> set[dt.date]:
    if cal_el is None:
        return set()
    bitmap = (cal_el.findtext("BitmapDays") or "").strip()
    vp = cal_el.find("ValidityPeriod")
    if vp is None or not bitmap:
        return set()
    start_raw = (vp.findtext("StartDateTime") or "").strip()
    end_raw = (vp.findtext("EndDateTime") or "").strip()
    if len(start_raw) < 10:
        return set()
    start_date = dt.date.fromisoformat(start_raw[:10])
    limit = len(bitmap)
    if len(end_raw) >= 10:
        end_date = dt.date.fromisoformat(end_raw[:10])
        span = (end_date - start_date).days + 1
        if span > 0:
            limit = min(limit, span)
    out: set[dt.date] = set()
    for i in range(limit):
        if bitmap[i] == "1":
            out.add(start_date + dt.timedelta(days=i))
    return out


def extract_pa_key(parent: ET.Element) -> str | None:
    for pti in parent.findall("PlannedTransportIdentifiers"):
        if (pti.findtext("ObjectType") or "").strip() == "PA":
            comp = (pti.findtext("Company") or "").strip()
            core = (pti.findtext("Core") or "").strip()
            var = (pti.findtext("Variant") or "").strip()
            year = (pti.findtext("TimetableYear") or "").strip()
            if core:
                return f"{comp}|{core}|{var}|{year}"
    return None


def make_uic_stop_id(cc: str, lpc: str) -> str:
    cc_clean = cc.strip().upper()
    lpc_clean = lpc.strip()
    lpc5 = lpc_clean.zfill(5) if lpc_clean.isdigit() and len(lpc_clean) <= 5 else lpc_clean
    prefix = COUNTRY_UIC_PREFIX.get(cc_clean, cc_clean)
    return f"{prefix}{lpc5}"


def parse_czptt_xml(xml_bytes: bytes) -> tuple[str, ParsedTrain | None, tuple[str, str, set[dt.date]] | None]:
    """Parses one CZPTTCISMessage or CZCanceledPTTMessage XML document.

    Returns (kind, parsed_train, cancel_info) where kind is 'PA', 'CANCEL', or 'SKIP'.
    """
    root = ET.fromstring(xml_bytes)
    tag = root.tag.split("}")[-1]

    if tag == "CZCanceledPTTMessage":
        pa_key = extract_pa_key(root)
        if not pa_key:
            return ("SKIP", None, None)
        cancel_ts = (root.findtext("CZPTTCancelation") or "").strip()
        cancel_dates = parse_bitmap_dates(root.find("PlannedCalendar"))
        if not cancel_dates:
            return ("SKIP", None, None)
        return ("CANCEL", None, (pa_key, cancel_ts, cancel_dates))

    if tag != "CZPTTCISMessage":
        return ("SKIP", None, None)

    ids_el = root.find("Identifiers")
    pa_key = extract_pa_key(ids_el) if ids_el is not None else None
    if not pa_key:
        return ("SKIP", None, None)

    info = root.find("CZPTTInformation")
    if info is None:
        return ("SKIP", None, None)

    creation_ts = (root.findtext("CZPTTCreation") or "").strip()

    train_name = ""
    for nsp in root.findall("NetworkSpecificParameter"):
        if (nsp.findtext("Name") or "").strip() == "CZTrainName":
            val = MULTI_SPACE_RE.sub(" ", (nsp.findtext("Value") or "").strip())
            if val:
                train_name = val
                break

    active_dates = parse_bitmap_dates(info.find("PlannedCalendar"))
    if not active_dates:
        return ("PA", None, None)

    raw_stops: list[tuple[str, str, str, int, int, int, str, str, str, str]] = []
    # Tuple fields: (cc, uic_id, clean_name, raw_arr_sec, raw_dep_sec, min_offset, ru, train_type, traffic_type, ctt, otn)
    # Using structured tuples to keep per-train parsing fast across 13k+ XML files
    for loc in info.findall("CZPTTLocation"):
        acts = {
            (a.findtext("TrainActivityType") or "").strip()
            for a in loc.findall("TrainActivity")
        }
        if PASSENGER_STOP_ACTIVITY not in acts:
            continue

        train_type = (loc.findtext("TrainType") or "").strip()
        traffic_type = (loc.findtext("TrafficType") or "").strip()
        if train_type not in ("", "1") or traffic_type in EXCLUDED_TRAFFIC_TYPES:
            continue

        cc = (loc.findtext("Location/CountryCodeISO") or "").strip().upper()
        lpc = (loc.findtext("Location/LocationPrimaryCode") or "").strip()
        raw_name = (loc.findtext("Location/PrimaryLocationName") or "").strip()
        if not lpc or not raw_name:
            continue

        arr_sec: int | None = None
        dep_sec: int | None = None
        offsets: list[int] = []
        timing_container = loc.find("TimingAtLocation")
        if timing_container is not None:
            for t_el in timing_container.findall("Timing"):
                qual = (t_el.get("TimingQualifierCode") or "").strip()
                off = int((t_el.findtext("Offset") or "0").strip() or "0")
                sec = parse_hms_seconds((t_el.findtext("Time") or "").strip(), off)
                if sec is None:
                    continue
                offsets.append(off)
                if qual == "ALA":
                    arr_sec = sec
                elif qual == "ALD":
                    dep_sec = sec

        if arr_sec is None and dep_sec is None:
            continue
        if arr_sec is None:
            arr_sec = dep_sec
        if dep_sec is None:
            dep_sec = arr_sec

        ru = (loc.findtext("ResponsibleRU") or "").strip()
        ctt = (loc.findtext("CommercialTrafficType") or "").strip()
        otn = (loc.findtext("OperationalTrainNumber") or "").strip()
        uic_id = make_uic_stop_id(cc, lpc)
        min_off = min(offsets) if offsets else 0
        raw_stops.append((
            cc,
            uic_id,
            clean_stop_name(raw_name),
            arr_sec,  # type: ignore[arg-type]
            dep_sec,  # type: ignore[arg-type]
            min_off,
            ru,
            traffic_type,
            ctt,
            otn,
        ))

    if len(raw_stops) < 2:
        return ("PA", None, None)

    # Prefer attributes from the first CZ passenger stop, falling back to first stop overall
    primary = next((s for s in raw_stops if s[0] == "CZ"), raw_stops[0])
    ru_code = primary[6] or next((s[6] for s in raw_stops if s[6]), "0000")
    traffic_type = primary[7] or next((s[7] for s in raw_stops if s[7]), "")
    ctt_code = primary[8] or next((s[8] for s in raw_stops if s[8]), "")
    otn = primary[9] or next((s[9] for s in raw_stops if s[9]), "")

    category = COMMERCIAL_TRAFFIC_TYPE.get(ctt_code) or TRAFFIC_TYPE_FALLBACK.get(traffic_type)
    if not category:
        return ("PA", None, None)

    # Shift negative offsets (cross-border overnight trains before CZ reference day) so all GTFS times >= 00:00:00
    min_offset = min(s[5] for s in raw_stops)
    shift_days = -min_offset if min_offset < 0 else 0
    shift_sec = shift_days * 86400
    if shift_days:
        active_dates = {d - dt.timedelta(days=shift_days) for d in active_dates}

    stops_out: list[StopPoint] = []
    prev_dep = -1
    last_idx = len(raw_stops) - 1
    for idx, (_, uic_id, name, a_sec, d_sec, _, _, _, _, _) in enumerate(raw_stops):
        arr = (d_sec + shift_sec) if idx == 0 else (a_sec + shift_sec)
        dep = (a_sec + shift_sec) if idx == last_idx else (d_sec + shift_sec)
        if dep < arr:
            dep = arr
        while prev_dep >= 0 and arr < prev_dep:
            arr += 86400
            dep += 86400
        if dep < arr:
            dep = arr
        prev_dep = dep
        stops_out.append(StopPoint(uic_id=uic_id, name=name, arr_sec=arr, dep_sec=dep))

    return (
        "PA",
        ParsedTrain(
            pa_key=pa_key,
            creation_ts=creation_ts,
            ru_code=ru_code,
            category=category,
            train_number=otn,
            train_name=train_name,
            stops=stops_out,
            active_dates=active_dates,
        ),
        None,
    )


def compress_calendar(
    dates: frozenset[dt.date],
) -> tuple[list[int], str, str, list[tuple[str, str]]]:
    """Encodes a set of active dates into GTFS calendar.txt row + minimal calendar_dates exceptions."""
    ordered = sorted(dates)
    start_d = ordered[0]
    end_d = ordered[-1]

    # Count present vs total occurrences for each weekday (0=Mon .. 6=Sun) within [start_d, end_d]
    present_by_wd = [0] * 7
    total_by_wd = [0] * 7
    total_days = (end_d - start_d).days + 1
    for i in range(total_days):
        cur = start_d + dt.timedelta(days=i)
        wd = cur.weekday()
        total_by_wd[wd] += 1
        if cur in dates:
            present_by_wd[wd] += 1

    bits = [
        1 if total_by_wd[wd] > 0 and (present_by_wd[wd] * 2 >= total_by_wd[wd]) else 0
        for wd in range(7)
    ]

    exceptions: list[tuple[str, str]] = []
    for i in range(total_days):
        cur = start_d + dt.timedelta(days=i)
        predicted = bits[cur.weekday()] == 1
        actual = cur in dates
        if actual and not predicted:
            exceptions.append((cur.strftime("%Y%m%d"), "1"))
        elif predicted and not actual:
            exceptions.append((cur.strftime("%Y%m%d"), "2"))

    return bits, start_d.strftime("%Y%m%d"), end_d.strftime("%Y%m%d"), exceptions


def decompress_xml_payload(raw_bytes: bytes) -> bytes:
    """Decompresses either gzip (.xml.zip on CIS JR monthly dirs) or PKZIP or raw XML."""
    if raw_bytes.startswith(b"\x1f\x8b"):
        return gzip.decompress(raw_bytes)
    if raw_bytes.startswith(b"PK\x03\x04"):
        with zipfile.ZipFile(io.BytesIO(raw_bytes)) as zf:
            for name in zf.namelist():
                if name.lower().endswith(".xml"):
                    return zf.read(name)
    return raw_bytes


def http_get_bytes(url: str, timeout: int = 30, retries: int = 3) -> bytes:
    last_err: Exception | None = None
    for attempt in range(retries):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
            with urllib.request.urlopen(req, timeout=timeout) as resp:
                return resp.read()
        except Exception as err:
            last_err = err
            if attempt + 1 < retries:
                time.sleep(0.8 * (attempt + 1))
    raise RuntimeError(f"Failed to fetch {url}: {last_err}") from last_err


def list_cisjr_hrefs(dir_url: str) -> list[str]:
    html = http_get_bytes(dir_url, timeout=25).decode("utf-8", errors="ignore")
    return re.findall(r'href="([^"]+)"', html, flags=re.IGNORECASE)


def detect_gvd_years(today: dt.date) -> tuple[int, int | None]:
    """Returns (active_gvd_year, optional_upcoming_gvd_year) available on portal.cisjr.cz."""
    hrefs = list_cisjr_hrefs(BASE_CISJR_URL)
    years = sorted({
        int(m.group(1))
        for h in hrefs
        if (m := re.search(r"/(\d{4})/?$", h.strip()))
    })
    if not years:
        raise RuntimeError(f"No GVD year directories found at {BASE_CISJR_URL}")

    # Czech timetable year Y starts on the second Sunday of December of calendar year Y-1.
    # For example, GVD 2027 runs 2026-12-13 .. 2027-12-11.
    expected_year = today.year + 1 if today.month == 12 and today.day >= 10 else today.year
    if expected_year in years:
        active = expected_year
    else:
        past_or_cur = [y for y in years if y <= expected_year]
        active = past_or_cur[-1] if past_or_cur else years[-1]

    future = [y for y in years if y > active]
    upcoming = future[0] if future else None
    return active, upcoming


def load_coords_lookup(
    seed_path: Path | None,
    sk_gtfs_zip: Path | None,
) -> tuple[dict[str, tuple[float, float]], dict[str, tuple[float, float]]]:
    by_uic: dict[str, tuple[float, float]] = {}
    by_name: dict[str, tuple[float, float]] = {}

    if seed_path and seed_path.exists():
        data = json.loads(seed_path.read_text(encoding="utf-8"))
        for k, v in data.get("by_uic", {}).items():
            if isinstance(v, list) and len(v) == 2:
                by_uic[str(k)] = (float(v[0]), float(v[1]))
        for k, v in data.get("by_name", {}).items():
            if isinstance(v, list) and len(v) == 2:
                by_name[str(k)] = (float(v[0]), float(v[1]))

    if sk_gtfs_zip and sk_gtfs_zip.exists():
        with zipfile.ZipFile(sk_gtfs_zip) as zf:
            if "stops.txt" in zf.namelist():
                with zf.open("stops.txt") as f:
                    for row in csv.DictReader(io.TextIOWrapper(f, encoding="utf-8")):
                        sid = (row.get("stop_id") or "").strip()
                        nm = (row.get("stop_name") or "").strip()
                        try:
                            lat = float(row.get("stop_lat") or 0)
                            lon = float(row.get("stop_lon") or 0)
                        except ValueError:
                            continue
                        if lat != 0.0 or lon != 0.0:
                            if sid:
                                by_uic.setdefault(sid, (lat, lon))
                            nb = normalize_name_basic(nm)
                            if nb:
                                by_name.setdefault(nb, (lat, lon))
    return by_uic, by_name


def _fetch_monthly_file(
    url: str,
    cache_file: Path | None,
) -> bytes:
    if cache_file is not None and cache_file.exists() and cache_file.stat().st_size > 0:
        return cache_file.read_bytes()
    data = http_get_bytes(url, timeout=25)
    if cache_file is not None:
        cache_file.parent.mkdir(parents=True, exist_ok=True)
        cache_file.write_bytes(data)
    return data


def collect_trains_from_sources(
    year: int | None,
    local_zip: Path | None,
    include_monthly: bool,
    cache_dir: Path | None,
) -> tuple[dict[str, ParsedTrain], str]:
    pa_records: dict[str, ParsedTrain] = {}
    cancellations: dict[str, list[tuple[str, set[dt.date]]]] = defaultdict(list)

    def ingest_xml(xml_bytes: bytes) -> None:
        kind, train, cancel = parse_czptt_xml(xml_bytes)
        if kind == "PA" and train is not None:
            prev = pa_records.get(train.pa_key)
            if prev is None or train.creation_ts >= prev.creation_ts:
                pa_records[train.pa_key] = train
        elif kind == "CANCEL" and cancel is not None:
            pa_key, cancel_ts, cancel_dates = cancel
            cancellations[pa_key].append((cancel_ts, cancel_dates))

    if local_zip is not None:
        source_url = str(local_zip)
        with zipfile.ZipFile(local_zip) as zf:
            for name in zf.namelist():
                if name.lower().endswith(".xml"):
                    ingest_xml(zf.read(name))
    else:
        assert year is not None
        year_url = f"{BASE_CISJR_URL}{year}/"
        hrefs = list_cisjr_hrefs(year_url)
        zip_href = next((h for h in hrefs if h.lower().endswith(f"jr{year}.zip")), None)
        if not zip_href:
            raise RuntimeError(f"JR{year}.ZIP not found in {year_url}")
        base_zip_url = (
            f"https://portal.cisjr.cz{zip_href}" if zip_href.startswith("/") else f"{year_url}{zip_href}"
        )
        source_url = base_zip_url

        if cache_dir is not None:
            base_cache = cache_dir / str(year) / f"JR{year}.ZIP"
            if base_cache.exists() and base_cache.stat().st_size > 1_000_000:
                raw_zip = base_cache.read_bytes()
            else:
                raw_zip = http_get_bytes(base_zip_url, timeout=90)
                base_cache.parent.mkdir(parents=True, exist_ok=True)
                base_cache.write_bytes(raw_zip)
        else:
            raw_zip = http_get_bytes(base_zip_url, timeout=90)

        with zipfile.ZipFile(io.BytesIO(raw_zip)) as zf:
            for name in zf.namelist():
                if name.lower().endswith(".xml"):
                    ingest_xml(zf.read(name))

        if include_monthly:
            month_dirs = sorted({
                m.group(1)
                for h in hrefs
                if (m := re.search(r"/(\d{4}-\d{2})/?$", h.strip()))
            })
            fetch_jobs: list[tuple[str, str, Path | None]] = []
            for ym in month_dirs:
                m_url = f"{year_url}{ym}/"
                m_hrefs = list_cisjr_hrefs(m_url)
                for h in m_hrefs:
                    if not h.lower().endswith(".xml.zip"):
                        continue
                    fname = h.rsplit("/", 1)[-1]
                    full_u = f"https://portal.cisjr.cz{h}" if h.startswith("/") else f"{m_url}{fname}"
                    c_path = (cache_dir / str(year) / ym / fname) if cache_dir else None
                    fetch_jobs.append((f"{ym}/{fname}", full_u, c_path))

            fetch_jobs.sort(key=lambda x: x[0])
            payloads: dict[str, bytes] = {}
            with ThreadPoolExecutor(max_workers=12) as pool:
                future_map = {
                    pool.submit(_fetch_monthly_file, u, cp): key
                    for key, u, cp in fetch_jobs
                }
                for fut in as_completed(future_map):
                    key = future_map[fut]
                    payloads[key] = fut.result()

            # Apply in strict chronological filename order
            for key, _, _ in fetch_jobs:
                xml_bytes = decompress_xml_payload(payloads[key])
                ingest_xml(xml_bytes)

    # Subtract cancellations whose timestamp is >= final PA creation timestamp
    for pa_key, train in list(pa_records.items()):
        for cancel_ts, cancel_dates in cancellations.get(pa_key, ()):
            if not cancel_ts or not train.creation_ts or cancel_ts >= train.creation_ts:
                train.active_dates -= cancel_dates
        if not train.active_dates:
            del pa_records[pa_key]

    return pa_records, source_url


def build_gtfs_zip(
    trains: list[ParsedTrain],
    coords_by_uic: dict[str, tuple[float, float]],
    coords_by_name: dict[str, tuple[float, float]],
    output_path: Path,
    feed_version: str,
) -> dict[str, object]:
    """Writes a GTFS ZIP archive from parsed SŽ trains and returns feed summary metrics."""
    if not trains:
        raise ValueError("No valid passenger trains to write to GTFS")

    stops_map: dict[str, tuple[str, float, float]] = {}
    agencies_used: set[str] = set()
    routes_map: dict[tuple[str, str, str, str], str] = {}
    service_map: dict[frozenset[dt.date], str] = {}
    all_dates: list[dt.date] = []

    for tr in trains:
        agencies_used.add(tr.ru_code)
        all_dates.extend(tr.active_dates)
        for st in tr.stops:
            if st.uic_id not in stops_map:
                lat, lon = (
                    coords_by_uic.get(st.uic_id)
                    or coords_by_name.get(normalize_name_basic(st.name))
                    or (0.0, 0.0)
                )
                stops_map[st.uic_id] = (st.name, lat, lon)

    global_start = min(all_dates).strftime("%Y%m%d")
    global_end = max(all_dates).strftime("%Y%m%d")

    output_path.parent.mkdir(parents=True, exist_ok=True)
    tmp_path = output_path.with_suffix(".zip.tmp")

    routes_rows: list[list[str]] = []
    trips_rows: list[list[str]] = []
    stop_times_rows: list[list[str]] = []
    calendar_rows: list[list[str]] = []
    calendar_dates_rows: list[list[str]] = []

    for trip_idx, tr in enumerate(sorted(trains, key=lambda x: (x.category, x.train_number, x.pa_key)), start=1):
        route_short = f"{tr.category} {tr.train_number}".strip()
        route_key = (tr.ru_code, route_short, tr.train_name, tr.category)
        route_id = routes_map.get(route_key)
        if route_id is None:
            route_id = f"R_{len(routes_rows) + 1}"
            routes_map[route_key] = route_id
            color, text_color = CATEGORY_COLORS.get(tr.category, ("E05A00", "FFFFFF"))
            routes_rows.append([
                route_id,
                tr.ru_code,
                route_short,
                tr.train_name,
                "2",
                color,
                text_color,
            ])

        frozen_dates = frozenset(tr.active_dates)
        service_id = service_map.get(frozen_dates)
        if service_id is None:
            service_id = f"SV_{len(service_map) + 1}"
            service_map[frozen_dates] = service_id
            bits, s_ymd, e_ymd, exceptions = compress_calendar(frozen_dates)
            calendar_rows.append([
                service_id,
                *[str(b) for b in bits],
                s_ymd,
                e_ymd,
            ])
            for ex_ymd, ex_type in exceptions:
                calendar_dates_rows.append([service_id, ex_ymd, ex_type])

        trip_id = f"T_{trip_idx}"
        headsign = tr.stops[-1].name
        trips_rows.append([
            route_id,
            service_id,
            trip_id,
            headsign,
            tr.train_number,
            "0",
        ])

        for seq, st in enumerate(tr.stops, start=1):
            stop_times_rows.append([
                trip_id,
                format_gtfs_seconds(st.arr_sec),
                format_gtfs_seconds(st.dep_sec),
                st.uic_id,
                str(seq),
            ])

    def write_csv_entry(zf: zipfile.ZipFile, filename: str, headers: list[str], rows: list[list[str]]) -> None:
        buf = io.StringIO(newline="")
        writer = csv.writer(buf, lineterminator="\n")
        writer.writerow(headers)
        writer.writerows(rows)
        zf.writestr(filename, buf.getvalue().encode("utf-8"))

    agency_rows = []
    for ru in sorted(agencies_used):
        ag_name, ag_url = AGENCY_BY_RU.get(ru, (f"RU {ru}", "https://portal.cisjr.cz"))
        agency_rows.append([ru, ag_name, ag_url, "Europe/Prague", "cs"])

    stops_rows = [
        [sid, nm, "", f"{lat:.5f}" if lat else "0", f"{lon:.5f}" if lon else "0"]
        for sid, (nm, lat, lon) in sorted(stops_map.items())
    ]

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
                "Správa železnic (CIS JŘ)",
                "https://portal.cisjr.cz",
                "cs",
                global_start,
                global_end,
                feed_version,
            ]],
        )

    tmp_path.replace(output_path)
    sha256 = hashlib.sha256(output_path.read_bytes()).hexdigest()
    stops_with_coords = sum(1 for _, (_, lat, lon) in stops_map.items() if lat != 0.0 or lon != 0.0)

    return {
        "version": feed_version,
        "feedStartDate": global_start,
        "feedEndDate": global_end,
        "stopsCount": len(stops_rows),
        "stopsWithCoords": stops_with_coords,
        "routesCount": len(routes_rows),
        "tripsCount": len(trips_rows),
        "stopTimesCount": len(stop_times_rows),
        "calendarsCount": len(calendar_rows),
        "sizeBytes": output_path.stat().st_size,
        "sha256": sha256,
    }


def main(argv: list[str] | None = None) -> int:
    default_seed = Path(__file__).resolve().parent / "stop_coords_seed.json"
    parser = argparse.ArgumentParser(description="Build Czech rail-only GTFS ZIP from Správa železnic CIS JŘ XMLs")
    parser.add_argument("--year", type=int, default=None, help="SŽ GVD year (e.g. 2027). Auto-detected if omitted.")
    parser.add_argument("--local-zip", type=Path, default=None, help="Convert a local JRyyyy.ZIP offline.")
    parser.add_argument("--include-monthly", action=argparse.BooleanOptionalAction, default=True, help="Apply monthly incremental XML updates when downloading online.")
    parser.add_argument("--cache-dir", type=Path, default=None, help="Optional cache directory for CIS JŘ archives.")
    parser.add_argument("--coords-seed", type=Path, default=default_seed, help="Path to stop_coords_seed.json.")
    parser.add_argument("--sk-gtfs-zip", type=Path, default=None, help="Optional Slovak GTFS ZIP to enrich shared/border stop coordinates.")
    parser.add_argument("--output", type=Path, required=True, help="Output path for cz_rail_gtfs.zip.")
    parser.add_argument("--upcoming-output", type=Path, default=None, help="Optional output path if an upcoming GVD year exists on portal.cisjr.cz.")
    parser.add_argument("--exclude-historic", action=argparse.BooleanOptionalAction, default=False, help="Exclude Czech historic/nostalgic operators (keeping KŽC PID S34) from --output/--upcoming-output.")
    parser.add_argument("--historic-output", type=Path, default=None, help="Optional output path for extracted Czech historic trains GTFS ZIP.")
    parser.add_argument("--historic-upcoming-output", type=Path, default=None, help="Optional output path for extracted upcoming-year Czech historic trains GTFS ZIP.")
    parser.add_argument("--meta-output", type=Path, default=None, help="Optional JSON metadata output path.")
    args = parser.parse_args(argv)

    coords_by_uic, coords_by_name = load_coords_lookup(args.coords_seed, args.sk_gtfs_zip)
    today = dt.date.today()

    upcoming_year: int | None = None
    if args.local_zip is not None:
        active_year = args.year or today.year
    elif args.year is not None:
        active_year = args.year
    else:
        active_year, upcoming_year = detect_gvd_years(today)

    records, source_url = collect_trains_from_sources(
        year=active_year,
        local_zip=args.local_zip,
        include_monthly=args.include_monthly and args.local_zip is None,
        cache_dir=args.cache_dir,
    )
    all_trains = list(records.values())
    regular_trains, historic_trains = split_regular_and_historic(all_trains)
    output_trains = regular_trains if args.exclude_historic else all_trains

    feed_version = f"sz-{active_year}-{today.strftime('%Y%m%d')}"
    summary = build_gtfs_zip(
        trains=output_trains,
        coords_by_uic=coords_by_uic,
        coords_by_name=coords_by_name,
        output_path=args.output,
        feed_version=feed_version,
    )
    summary["gvdYear"] = active_year
    summary["sourceUrl"] = source_url
    summary["generatedAtUtc"] = dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    summary["historicTripsExtracted"] = len(historic_trains) if (args.exclude_historic or args.historic_output is not None) else 0

    if args.historic_output is not None and historic_trains:
        hist_version = f"sz-hist-{active_year}-{today.strftime('%Y%m%d')}"
        hist_summary = build_gtfs_zip(
            trains=historic_trains,
            coords_by_uic=coords_by_uic,
            coords_by_name=coords_by_name,
            output_path=args.historic_output,
            feed_version=hist_version,
        )
        hist_summary["gvdYear"] = active_year
        hist_summary["sourceUrl"] = source_url
        summary["historic"] = hist_summary
        print(
            f"Built {args.historic_output}: gvd={active_year}, stops={hist_summary['stopsCount']} "
            f"(coords={hist_summary['stopsWithCoords']}), routes={hist_summary['routesCount']}, "
            f"trips={hist_summary['tripsCount']}, size={hist_summary['sizeBytes']} B"
        )

    if args.upcoming_output is not None and upcoming_year is not None and args.local_zip is None:
        up_records, up_source = collect_trains_from_sources(
            year=upcoming_year,
            local_zip=None,
            include_monthly=args.include_monthly,
            cache_dir=args.cache_dir,
        )
        if up_records:
            up_all = list(up_records.values())
            up_regular, up_historic = split_regular_and_historic(up_all)
            up_output_trains = up_regular if args.exclude_historic else up_all
            if up_output_trains:
                up_version = f"sz-{upcoming_year}-{today.strftime('%Y%m%d')}"
                up_summary = build_gtfs_zip(
                    trains=up_output_trains,
                    coords_by_uic=coords_by_uic,
                    coords_by_name=coords_by_name,
                    output_path=args.upcoming_output,
                    feed_version=up_version,
                )
                up_summary["gvdYear"] = upcoming_year
                up_summary["sourceUrl"] = up_source
                up_summary["historicTripsExtracted"] = len(up_historic) if (args.exclude_historic or args.historic_upcoming_output is not None) else 0
                summary["upcoming"] = up_summary
            if args.historic_upcoming_output is not None and up_historic:
                up_hist_version = f"sz-hist-{upcoming_year}-{today.strftime('%Y%m%d')}"
                up_hist_summary = build_gtfs_zip(
                    trains=up_historic,
                    coords_by_uic=coords_by_uic,
                    coords_by_name=coords_by_name,
                    output_path=args.historic_upcoming_output,
                    feed_version=up_hist_version,
                )
                up_hist_summary["gvdYear"] = upcoming_year
                up_hist_summary["sourceUrl"] = up_source
                summary["historicUpcoming"] = up_hist_summary

    if args.meta_output is not None:
        args.meta_output.parent.mkdir(parents=True, exist_ok=True)
        args.meta_output.write_text(json.dumps(summary, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    print(
        f"Built {args.output}: gvd={active_year}, stops={summary['stopsCount']} "
        f"(coords={summary['stopsWithCoords']}), routes={summary['routesCount']}, "
        f"trips={summary['tripsCount']}, size={summary['sizeBytes']} B"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
