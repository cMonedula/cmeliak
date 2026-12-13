#!/usr/bin/env python3
"""Fetch and normalize ZSR weekly planned closures (PDF) and ZSSK public closures HTML into JSON."""

from __future__ import annotations

import argparse
import html as html_lib
import io
import json
import re
import sys
import unicodedata
from dataclasses import dataclass, field
from datetime import date, datetime, timedelta
from html.parser import HTMLParser
from pathlib import Path
from typing import Any
from urllib.parse import unquote, urljoin
from zoneinfo import ZoneInfo

ZSR_PLAN_URL = "https://www.zsr.sk/sluzby-verejnosti/pre-cestujucich/plan-vyluk/"
ZSSK_CLOSURES_URL = "https://www.zssk.sk/vyluky/"
BRATISLAVA_TZ = ZoneInfo("Europe/Bratislava")
HTTP_TIMEOUT_SEC = 25
USER_AGENT = "Cmeliak-PlannedClosuresBot/1.0 (+https://github.com/cMonedula/cmeliak)"

DAY_NAMES = ("po", "ut", "st", "st.", "št", "št.", "pi", "so", "ne")

STATION_ABBREV_RULES: list[tuple[re.Pattern[str], str]] = [
    (re.compile(r"\bHr\.?\s*Dúbrava\b", re.IGNORECASE), "Hronská Dúbrava"),
    (re.compile(r"\bZvolen\s+OS\b", re.IGNORECASE), "Zvolen osobná stanica"),
    (re.compile(r"\bZvolen\s+os\.?\s*st\.?", re.IGNORECASE), "Zvolen osobná stanica"),
    (re.compile(r"\bSp\.?\s*Vlachy\b", re.IGNORECASE), "Spišské Vlachy"),
    (re.compile(r"\bSlovenské\s+N\.?\s*M\.(?=\s|$|,)", re.IGNORECASE), "Slovenské Nové Mesto"),
    (re.compile(r"\bDevínska\s+N\.?\s*V\.(?=\s|$|,)", re.IGNORECASE), "Devínska Nová Ves"),
    (re.compile(r"\bV\.?\s*Leváre\b", re.IGNORECASE), "Veľké Leváre"),
    (re.compile(r"\bTrnovec\s+n\.?\s*V\.(?=\s|$|,)", re.IGNORECASE), "Trnovec nad Váhom"),
    (re.compile(r"\bTrenč\.?\s*Bohuslavice\b", re.IGNORECASE), "Trenčianske Bohuslavice"),
    (re.compile(r"\bKysucké\s+N\.?\s*M\.(?=\s|$|,)", re.IGNORECASE), "Kysucké Nové Mesto"),
    (re.compile(r"\bNové\s+M\.?\s*n\.?\s*V\b", re.IGNORECASE), "Nové Mesto nad Váhom"),
    (re.compile(r"\bNové\s+MnV\b", re.IGNORECASE), "Nové Mesto nad Váhom"),
    (re.compile(r"\bKrásna\s+nad\s+H\.(?=\s|$|,)", re.IGNORECASE), "Krásna nad Hornádom"),
    (re.compile(r"\bHaniska\s+pri\s+K\.(?=\s|$|,)", re.IGNORECASE), "Haniska pri Košiciach"),
    (re.compile(r"\bBratislava\s+hl\.?\s*st\.?", re.IGNORECASE), "Bratislava hlavná stanica"),
    (re.compile(r"\bPrievidza\s+NS\b", re.IGNORECASE), "Prievidza"),
]

# Cut off track/infrastructure descriptions that appear inside Miesto konania after the section name.
TECH_SUFFIX_CUT_RE = re.compile(
    r"(?:,\s*(?:úsek|s\s+pokr|k\.|v\.|časť)|"
    r"\b(?:úsek\s+koľ|úsek\s+k\.|úsek\s+od|celá\s+ŽST|časť\s+SZZ|SZZ\b|TZZ\b|PZZ\b|"
    r"s\s+pokr\.|v\s+pokr\.|v\s+zmysle|napätie\s+rozvodu|št\.\s*hr\.\s*(?:AT|CZ|SK)|"
    r"\+?\s*TV\b|nsk\b|psk\b|k\.?\s*č\.|v\.?\s*č\.|výh\.?\s*č\.|výhybka\s*č\.|ko[lľ]aj\s*č\.))",
    re.IGNORECASE,
)

# Split "Station A - Station B" only when hyphen/en-dash has surrounding whitespace or after a dot.
ENDPOINT_SPLIT_RE = re.compile(r"\s+[-–—]\s+|(?<=\.)\s*[-–—]\s*")
TRAILING_TRACK_RE = re.compile(
    r"(?:\s+(?:\d+(?:[,.\s/a-z]*\d+)*(?:\s*[a-z])?|z))+$",
    re.IGNORECASE,
)
TIME_HHMM_RE = re.compile(r"\b(\d{1,2}):(\d{2})\b")
WEEK_RANGE_RE = re.compile(
    r"(\d{1,2})\.(\d{1,2})\.(\d{4})\s*[-–—]\s*(\d{1,2})\.(\d{1,2})\.(\d{4})"
)
TRAIN_CODE_RE = re.compile(
    r"\b(Os|R|REX|Ex|EC|IC|EN|SC|RR|Zr|RJ|LE|RJX|NJ)\s*(\d{2,5})\b",
    re.IGNORECASE,
)


@dataclass
class RawZsrRow:
    akcia: str
    etapa: str
    location: str
    purpose: str
    start_time: str
    end_time: str
    duration_min: str
    dates: list[str]
    until_date: str
    note: str
    nad: str
    region: str = ""
    source_url: str = ZSR_PLAN_URL


def normalize_sk(text: str) -> str:
    nfd = unicodedata.normalize("NFD", text)
    stripped = "".join(ch for ch in nfd if unicodedata.category(ch) != "Mn")
    return re.sub(r"\s+", " ", stripped).strip().lower()


def clean_cell(val: Any) -> str:
    if val is None:
        return ""
    return re.sub(r"\s+", " ", str(val)).strip()


def expand_station_abbreviations(text: str) -> str:
    out = re.sub(r"\s+", " ", text).strip()
    for pattern, replacement in STATION_ABBREV_RULES:
        out = pattern.sub(replacement, out)
    return out


def is_passing_loop(station_name: str) -> bool:
    norm = normalize_sk(station_name)
    return (
        norm.startswith("vyh.")
        or norm.startswith("vyh ")
        or norm.startswith("odb.")
        or norm.startswith("odb ")
        or "vyhyb" in norm
    )


def extract_endpoints(location: str) -> list[str]:
    if not location:
        return []
    expanded = expand_station_abbreviations(location)
    # Remove parenthetical technical notes like "(TV Slivník po ÚO 422)".
    without_parens = re.sub(r"\([^)]*\)", " ", expanded)
    # Take the first comma-separated segment if it already looks like "A - B, Detail..."
    first_chunk = without_parens.split(",")[0].strip()
    # Strip inline passing-loop switch numbers (e.g. "Výh. Slivník výh. č. 8 - Slanec") before tech cut.
    first_chunk = re.sub(r"\bv[ýy]h\.?\s*č\.?\s*\d+[a-z]*\b", " ", first_chunk, flags=re.IGNORECASE).strip()
    cut_match = TECH_SUFFIX_CUT_RE.search(first_chunk)
    head = first_chunk[: cut_match.start()].strip() if cut_match else first_chunk
    head = re.sub(r"\s*TE\s*=.*$", "", head, flags=re.IGNORECASE).strip()
    if not head:
        return []

    raw_parts = ENDPOINT_SPLIT_RE.split(head)
    endpoints: list[str] = []
    for part in raw_parts:
        cleaned = re.sub(r"\s*[+].*$", "", part).strip()
        cleaned = TRAILING_TRACK_RE.sub("", cleaned).strip(" ,.;:-–—")
        cleaned = re.sub(r"\s+", " ", cleaned)
        if len(cleaned) >= 3 and not cleaned.isdigit():
            if normalize_sk(cleaned) not in {normalize_sk(x) for x in endpoints}:
                endpoints.append(cleaned)
    return endpoints[:2]


def parse_hhmm_to_min(raw: str) -> int | None:
    m = TIME_HHMM_RE.search(raw or "")
    if not m:
        return None
    hh = int(m.group(1))
    mm = int(m.group(2))
    if not (0 <= hh <= 24 and 0 <= mm <= 59):
        return None
    if hh == 24 and mm > 0:
        return None
    return hh * 60 + mm


def format_date_sk(iso_date: str) -> str:
    d = date.fromisoformat(iso_date)
    return f"{d.day}. {d.month}. {d.year}"


def should_drop_noise_row(row: RawZsrRow) -> bool:
    note_norm = normalize_sk(row.note)
    loc_norm = normalize_sk(row.location)
    nad_flag = row.nad.strip().upper() == "A"
    has_passenger_impact = (
        nad_flag
        or "neprejazdn" in note_norm
        or "opatr.v osd" in note_norm
        or "opatrenia dopravcov" in note_norm
    )
    if has_passenger_impact:
        return False

    if re.search(r"\bsrt\b", loc_norm):
        return True
    if "bez obmedzenia" in loc_norm or "bez obmedzenia" in note_norm:
        return True
    if "pochodzka v tuneli" in note_norm:
        return True
    if loc_norm.startswith("tns ") or "nakl.st" in loc_norm or "nakladna stanica" in loc_norm:
        return True
    if "osvetl" in normalize_sk(row.purpose) or "osvetl" in loc_norm:
        return True
    return False


def _epoch_ms(d: date, minutes_from_midnight: int) -> int:
    if minutes_from_midnight >= 1440:
        dt = datetime(d.year, d.month, d.day, 0, 0, tzinfo=BRATISLAVA_TZ) + timedelta(minutes=minutes_from_midnight)
    else:
        dt = datetime(d.year, d.month, d.day, minutes_from_midnight // 60, minutes_from_midnight % 60, tzinfo=BRATISLAVA_TZ)
    return int(dt.timestamp() * 1000)


def _slugify(text: str) -> str:
    s = re.sub(r"[^a-z0-9]+", "-", normalize_sk(text)).strip("-")
    return s[:48] or "x"


def _merge_passing_loop_rows(rows: list[RawZsrRow]) -> list[tuple[list[RawZsrRow], list[str]]]:
    """Merge rows sharing an action/time/dates across a passing loop (Výh.) into direct station endpoints."""
    groups: dict[tuple[str, str, str, tuple[str, ...], str], list[RawZsrRow]] = {}
    for row in rows:
        key = (
            clean_cell(row.akcia),
            clean_cell(row.start_time),
            clean_cell(row.end_time),
            tuple(sorted(set(row.dates))),
            clean_cell(row.nad).upper(),
        )
        groups.setdefault(key, []).append(row)

    merged_entries: list[tuple[list[RawZsrRow], list[str]]] = []
    for grp_rows in groups.values():
        with_eps = [(r, extract_endpoints(r.location)) for r in grp_rows]
        used = [False] * len(with_eps)
        for i, (row_a, eps_a) in enumerate(with_eps):
            if used[i] or len(eps_a) != 2:
                continue
            loop_idxs_a = [k for k, ep in enumerate(eps_a) if is_passing_loop(ep)]
            if len(loop_idxs_a) != 1:
                continue
            loop_a = normalize_sk(eps_a[loop_idxs_a[0]])
            non_loop_a = eps_a[1 - loop_idxs_a[0]]
            paired = False
            for j in range(i + 1, len(with_eps)):
                if used[j]:
                    continue
                row_b, eps_b = with_eps[j]
                if len(eps_b) != 2:
                    continue
                loop_idxs_b = [k for k, ep in enumerate(eps_b) if is_passing_loop(ep)]
                if len(loop_idxs_b) != 1:
                    continue
                loop_b = normalize_sk(eps_b[loop_idxs_b[0]])
                non_loop_b = eps_b[1 - loop_idxs_b[0]]
                if loop_a == loop_b and normalize_sk(non_loop_a) != normalize_sk(non_loop_b):
                    used[i] = True
                    used[j] = True
                    merged_entries.append(([row_a, row_b], [non_loop_a, non_loop_b]))
                    paired = True
                    break
            if paired:
                continue

        for idx, (row, eps) in enumerate(with_eps):
            if used[idx]:
                continue
            real_eps = [ep for ep in eps if not is_passing_loop(ep)]
            if real_eps:
                merged_entries.append(([row], real_eps))
    return merged_entries


_ZSR_PURPOSE_MAP: list[tuple[re.Pattern[str], str]] = [
    (re.compile(r"\bKRV\b"), "Komplexná rekonštrukcia výhybiek"),
    (re.compile(r"\bKRŽZ\b"), "Komplexná rekonštrukcia železničného zvršku"),
    (re.compile(r"\bKRTV\b"), "Komplexná rekonštrukcia trakčného vedenia"),
    (re.compile(r"\bKR\s+nástupiska\b", re.IGNORECASE), "Komplexná rekonštrukcia nástupiska"),
    (re.compile(r"\bÚ\s+TV\b"), "Údržba trakčného vedenia"),
    (re.compile(r"\bRek\.?\s*výhybky\b", re.IGNORECASE), "Rekonštrukcia výhybky"),
    (re.compile(r"\bRekonšrukcia\s+výhybky\b", re.IGNORECASE), "Rekonštrukcia výhybky"),
]

_ZSR_NOISE_NOTE_RES: list[re.Pattern[str]] = [
    re.compile(r"\bZdruženie\s+[^,.;|]+", re.IGNORECASE),
    re.compile(
        r"\b(?:TSS\s+GRADE|AŽD|LIVED(?:\s*,?\s*s\.?\s*r\.?\s*o\.?)?|EUROVIA(?:\s+SK)?|STRABAG|Subterra|Skanska)\b",
        re.IGNORECASE,
    ),
    re.compile(r"\bopatr\.?\s*v\s+OsD\b", re.IGNORECASE),
    re.compile(r"\bopatrenia\s+dopravcov\b", re.IGNORECASE),
]


def _expand_zsr_purpose(purpose: str) -> str:
    out = clean_cell(purpose)
    if not out:
        return ""
    for pat, repl in _ZSR_PURPOSE_MAP:
        out = pat.sub(repl, out)
    return re.sub(r"\s+", " ", out).strip()


def _clean_zsr_note(note: str) -> str:
    if not note:
        return ""
    parts: list[str] = []
    for raw_seg in note.split("|"):
        seg = raw_seg.strip()
        for pat in _ZSR_NOISE_NOTE_RES:
            seg = pat.sub(" ", seg)
        seg = re.sub(r"\s*,\s*(?:,\s*)+", ", ", seg)
        seg = re.sub(r"\s+", " ", seg).strip(" ,.;|-")
        if seg and seg not in parts:
            parts.append(seg)
    return ", ".join(parts)


def _format_raw_date_sk(raw_date: str) -> str:
    m = re.fullmatch(r"\s*(\d{1,2})\.(\d{1,2})\.(20\d{2})\s*", raw_date or "")
    if not m:
        return clean_cell(raw_date)
    try:
        d = date(int(m.group(3)), int(m.group(2)), int(m.group(1)))
        return f"{d.day}. {d.month}. {d.year}"
    except ValueError:
        return clean_cell(raw_date)


def process_zsr_rows(rows: list[RawZsrRow], generated_epoch_ms: int) -> list[dict[str, Any]]:
    filtered = [r for r in rows if r.dates and not should_drop_noise_row(r)]
    merged = _merge_passing_loop_rows(filtered)
    items: list[dict[str, Any]] = []
    seen_ids: set[str] = set()

    for grp_rows, endpoints in merged:
        rep = grp_rows[0]
        sorted_dates = sorted(set(d for r in grp_rows for d in r.dates))
        if not sorted_dates:
            continue

        start_min = parse_hhmm_to_min(rep.start_time)
        end_min = parse_hhmm_to_min(rep.end_time)
        if start_min is None:
            start_min = 0
        if end_min is None or end_min < start_min:
            end_min = 1440

        windows = [{"date": d, "startMin": start_min, "endMin": end_min} for d in sorted_dates]
        valid_from_ms = _epoch_ms(date.fromisoformat(sorted_dates[0]), start_min)
        valid_until_ms = _epoch_ms(date.fromisoformat(sorted_dates[-1]), end_min)

        combined_notes = " | ".join(dict.fromkeys(r.note for r in grp_rows if r.note))
        note_norm = normalize_sk(combined_notes)
        nad_flag = any(r.nad.strip().upper() == "A" for r in grp_rows)
        is_impassable = "neprejazdn" in note_norm
        is_measures = "opatr.v osd" in note_norm or "opatrenia dopravcov" in note_norm
        minor_track_work = not (nad_flag or is_impassable or is_measures)

        if is_impassable:
            severity = "CANCELLED"
        elif nad_flag:
            severity = "NAD"
        else:
            severity = "INFO"

        section_label = " - ".join(endpoints)
        status_phrase = (
            "Neprejazdný úsek"
            if is_impassable
            else "Náhradná autobusová doprava (NAD)"
            if nad_flag
            else "Opatrenia v osobnej doprave"
            if is_measures
            else "Práce na trati bez NAD"
        )
        text_parts = [status_phrase]
        expanded_purpose = _expand_zsr_purpose(rep.purpose)
        if expanded_purpose:
            text_parts.append(expanded_purpose)
        cleaned_note = _clean_zsr_note(combined_notes)
        if cleaned_note:
            text_parts.append(cleaned_note)
        until_formatted = _format_raw_date_sk(rep.until_date)
        if until_formatted and until_formatted != format_date_sk(sorted_dates[-1]):
            text_parts.append(f"Plánované trvanie do {until_formatted}")
        text = ". ".join(part.rstrip(".") for part in text_parts if part).strip() + "."

        item_id = f"zsr:{_slugify(rep.akcia or 'row')}:{_slugify(section_label)}:{sorted_dates[0]}:{start_min}"
        if item_id in seen_ids:
            continue
        seen_ids.add(item_id)

        items.append(
            {
                "id": item_id,
                "carrier": "ŽSR Plán výluk",
                "severity": severity,
                "planned": True,
                "minorTrackWork": minor_track_work,
                "text": text,
                "endpoints": endpoints,
                "windows": windows,
                "validFromMs": valid_from_ms,
                "validUntilMs": valid_until_ms,
                "trains": [],
                "epochMs": generated_epoch_ms,
                "link": rep.source_url,
            }
        )

    return items


class _HrefParser(HTMLParser):
    def __init__(self) -> None:
        super().__init__()
        self._in_a = False
        self._href = ""
        self._buf: list[str] = []
        self.links: list[tuple[str, str]] = []

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        if tag.lower() == "a":
            self._in_a = True
            self._href = dict(attrs).get("href") or ""
            self._buf = []

    def handle_data(self, data: str) -> None:
        if self._in_a:
            self._buf.append(data)

    def handle_endtag(self, tag: str) -> None:
        if tag.lower() == "a" and self._in_a:
            self.links.append((self._href.strip(), re.sub(r"\s+", " ", "".join(self._buf)).strip()))
            self._in_a = False


def discover_zsr_weekly_pdf_urls(html: str, base_url: str = ZSR_PLAN_URL) -> list[tuple[str, str]]:
    parser = _HrefParser()
    parser.feed(html)
    results: list[tuple[str, str]] = []
    seen: set[str] = set()
    for href, label in parser.links:
        if not href:
            continue
        href_no_frag = href.split("#")[0]
        if ".pdf" not in href_no_frag.lower():
            continue
        decoded_href = unquote(href_no_frag)
        combined_norm = normalize_sk(f"{decoded_href} {label}")
        if any(bad in combined_norm for bad in ("mesac", "rocn", "dvojrocn", "dlhodob", "schvalene")):
            continue
        is_weekly = any(ok in combined_norm for ok in ("tyzden", "tyzd", "povolene"))
        if not is_weekly:
            continue
        abs_url = urljoin(base_url, href_no_frag)
        if abs_url not in seen:
            seen.add(abs_url)
            display_label = label or unquote(abs_url.rsplit("/", 1)[-1])
            results.append((abs_url, display_label))
    return results


def parse_week_date_range(page_text: str) -> tuple[date, date] | None:
    m = WEEK_RANGE_RE.search(page_text or "")
    if not m:
        return None
    try:
        start = date(int(m.group(3)), int(m.group(2)), int(m.group(1)))
        end = date(int(m.group(6)), int(m.group(5)), int(m.group(4)))
        if end < start or (end - start).days > 14:
            return None
        return start, end
    except ValueError:
        return None


def _build_week_day_map(week_start: date, week_end: date) -> tuple[dict[int, str], list[str]]:
    by_day_num: dict[int, str] = {}
    ordered_iso: list[str] = []
    cur = week_start
    while cur <= week_end and len(ordered_iso) < 7:
        iso = cur.isoformat()
        by_day_num[cur.day] = iso
        ordered_iso.append(iso)
        cur += timedelta(days=1)
    return by_day_num, ordered_iso


def _extract_header_vertical_lines(page: Any) -> list[float]:
    words = page.extract_words() or []
    header_words = [
        w
        for w in words
        if normalize_sk(w.get("text", "")) in ("p.c.", "akcia", "etapa", "miesto", "poznamka")
    ]
    if header_words:
        header_top = min(float(w["top"]) for w in header_words)
        header_bottom = max(float(w["bottom"]) for w in header_words)
        v_edges = sorted(
            {
                round(float(e["x0"]), 1)
                for e in (page.edges or [])
                if e.get("orientation") == "v"
                and float(e["top"]) <= header_bottom + 25.0
                and float(e["bottom"]) >= header_top - 10.0
            }
        )
        if len(v_edges) >= 10:
            return v_edges

    if getattr(page, "page_number", 1) == 1:
        v_edges = sorted(
            {
                round(float(e["x0"]), 1)
                for e in (page.edges or [])
                if e.get("orientation") == "v" and float(e["top"]) < 160.0
            }
        )
        if len(v_edges) >= 10:
            return v_edges
    return []


def extract_rows_from_zsr_pdf(pdf_bytes: bytes, source_url: str = ZSR_PLAN_URL) -> list[RawZsrRow]:
    import pdfplumber  # Lazy import so unit tests run with stdlib alone.

    rows_out: list[RawZsrRow] = []
    with pdfplumber.open(io.BytesIO(pdf_bytes)) as pdf:
        if not pdf.pages:
            return rows_out
        page0_text = pdf.pages[0].extract_text() or ""
        week_range = parse_week_date_range(page0_text)
        if week_range is None:
            return rows_out
        day_num_map, week_days_iso = _build_week_day_map(*week_range)
        current_region = ""
        page0_v_lines = _extract_header_vertical_lines(pdf.pages[0])

        for page in pdf.pages:
            v_lines = _extract_header_vertical_lines(page)
            if len(v_lines) < 10:
                v_lines = page0_v_lines
            if len(v_lines) >= 10:
                table_settings: dict[str, Any] = {
                    "vertical_strategy": "explicit",
                    "explicit_vertical_lines": v_lines,
                    "horizontal_strategy": "lines",
                    "snap_tolerance": 3,
                    "join_tolerance": 3,
                }
            else:
                table_settings = {
                    "vertical_strategy": "lines",
                    "horizontal_strategy": "lines",
                    "snap_tolerance": 3,
                    "join_tolerance": 3,
                }

            tables = page.extract_tables(table_settings) or []
            for table in tables:
                col_map, header_row_idx = _detect_column_map(table)
                if "location" not in col_map:
                    continue
                for raw_row in table[header_row_idx + 1 :]:
                    if not raw_row:
                        continue
                    cells = [clean_cell(c) for c in raw_row]
                    non_empty = [c for c in cells if c]
                    if not non_empty:
                        continue

                    loc = _cell_at(cells, col_map["location"])
                    akcia = _cell_at(cells, col_map.get("akcia", 2))
                    etapa = _cell_at(cells, col_map.get("etapa", 3))

                    if normalize_sk(loc) == "miesto konania":
                        continue
                    if "time_combined" in col_map:
                        t_norm = normalize_sk(_cell_at(cells, col_map["time_combined"]))
                        if "od do min" in t_norm or t_norm == "od do min.":
                            continue

                    if not loc:
                        joined_banner = "".join(non_empty).strip()
                        if (
                            not akcia
                            and len(joined_banner) <= 35
                            and not any(ch.isdigit() for ch in joined_banner)
                            and normalize_sk(joined_banner) not in ("od do min.", "od do min")
                        ):
                            current_region = joined_banner
                        continue

                    purpose = _cell_at(cells, col_map.get("purpose", 6))
                    if "time_combined" in col_map:
                        time_cell = _cell_at(cells, col_map["time_combined"])
                        time_matches = list(TIME_HHMM_RE.finditer(time_cell))
                        if len(time_matches) >= 2:
                            start_time = f"{int(time_matches[0].group(1)):02d}:{time_matches[0].group(2)}"
                            end_time = f"{int(time_matches[1].group(1)):02d}:{time_matches[1].group(2)}"
                            tail = time_cell[time_matches[1].end() :]
                            m_dur = re.search(r"\b(\d{1,4})\b", tail)
                            duration_min = m_dur.group(1) if m_dur else ""
                        elif len(time_matches) == 1:
                            start_time = f"{int(time_matches[0].group(1)):02d}:{time_matches[0].group(2)}"
                            end_time = ""
                            tail = time_cell[time_matches[0].end() :]
                            m_dur = re.search(r"\b(\d{1,4})\b", tail)
                            duration_min = m_dur.group(1) if m_dur else ""
                        else:
                            start_time = ""
                            end_time = ""
                            m_dur = re.search(r"\b(\d{1,4})\b", time_cell)
                            duration_min = m_dur.group(1) if m_dur else ""
                    else:
                        start_time = _cell_at(cells, col_map.get("start_time", 7))
                        end_time = _cell_at(cells, col_map.get("end_time", 8))
                        duration_min = _cell_at(cells, col_map.get("duration", 9))

                    until_date = _cell_at(cells, col_map.get("until", 15))
                    note = _cell_at(cells, col_map.get("note", 16))
                    nad = _cell_at(cells, col_map.get("nad", len(cells) - 1)).strip().upper()

                    day_cols = col_map.get("day_cols") or list(range(8, min(15, len(cells))))
                    active_dates: list[str] = []
                    for offset, col_idx in enumerate(day_cols):
                        val = _cell_at(cells, col_idx)
                        if not val:
                            continue
                        if val.isdigit():
                            matched_iso = day_num_map.get(int(val))
                            if matched_iso:
                                active_dates.append(matched_iso)
                                continue
                        if 0 <= offset < len(week_days_iso):
                            active_dates.append(week_days_iso[offset])

                    if not active_dates:
                        continue

                    rows_out.append(
                        RawZsrRow(
                            akcia=akcia,
                            etapa=etapa,
                            location=loc,
                            purpose=purpose,
                            start_time=start_time,
                            end_time=end_time,
                            duration_min=duration_min,
                            dates=active_dates,
                            until_date=until_date,
                            note=note,
                            nad="A" if nad == "A" else "N",
                            region=current_region,
                            source_url=source_url,
                        )
                    )
    return rows_out


def _cell_at(cells: list[str], idx: int) -> str:
    if 0 <= idx < len(cells):
        return cells[idx]
    return ""


def _detect_column_map(table: list[list[Any]]) -> tuple[dict[str, Any], int]:
    col_map: dict[str, Any] = {}
    day_indices: list[int] = []
    header_row_idx = -1

    for r_idx, row in enumerate(table[:12]):
        if not row:
            continue
        norms = [normalize_sk(clean_cell(c)) for c in row]
        if any("miesto konania" in n for n in norms) or ("akcia" in norms and "etapa" in norms):
            header_row_idx = r_idx
            break

    if header_row_idx < 0:
        return col_map, 0

    scan_end = min(len(table), header_row_idx + 2)
    for row in table[header_row_idx:scan_end]:
        if not row:
            continue
        for idx, raw in enumerate(row):
            norm = normalize_sk(clean_cell(raw))
            if not norm:
                continue
            if norm in ("p.c.", "pc"):
                col_map["pc"] = idx
            elif norm == "akcia":
                col_map["akcia"] = idx
            elif norm == "etapa":
                col_map["etapa"] = idx
            elif "miesto konania" in norm:
                col_map["location"] = idx
            elif norm == "ucel":
                col_map["purpose"] = idx
            elif "planovany cas" in norm:
                col_map["time_combined"] = idx
            elif norm == "od":
                col_map["start_time"] = idx
            elif norm == "do" and "start_time" in col_map and idx == col_map["start_time"] + 1:
                col_map["end_time"] = idx
            elif norm in ("min.", "min"):
                col_map["duration"] = idx
            elif norm in ("po", "ut", "st", "st.", "pi", "so", "ne"):
                if idx not in day_indices:
                    day_indices.append(idx)
            elif norm == "do" and (idx >= 12 or (day_indices and idx > max(day_indices))):
                col_map["until"] = idx
            elif "poznamka" in norm:
                col_map["note"] = idx
            elif norm in ("nad", "d a n", "n a d", "dan"):
                col_map["nad"] = idx

    if len(day_indices) == 7:
        col_map["day_cols"] = sorted(day_indices)
    return col_map, header_row_idx


_VOID_HTML_TAGS = frozenset(
    {"area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr"}
)
_BLOCK_HTML_TAGS = frozenset({"p", "div", "br", "li", "tr", "td", "th", "h1", "h2", "h3", "h4", "h5", "h6", "o:p"})
_DATETIME_DMY_HM_RE = re.compile(r"\b(\d{1,2})\.(\d{1,2})\.(\d{4})\s+(\d{1,2}):(\d{2})\b")
_ONCLICK_HIDDEN_ROW_RE = re.compile(r"showHideRow\s*\(\s*['\"]([^'\"]+)['\"]", re.IGNORECASE)
_MAIN_ROW_IDX_RE = re.compile(r"\bmain_row(\d+)\b", re.IGNORECASE)


@dataclass
class _ZsskTableRow:
    row_idx: int
    row_id: str
    onclick: str
    classes: str
    stanice_attr: str
    vlaky_attr: str
    datum_attr: str
    td_texts: list[str]
    td2_first_text: str
    nad_td_has_icon: bool


class _ExclusionsTableParser(HTMLParser):
    """Stdlib HTMLParser for ZSSK #exclusionsTable when BeautifulSoup is unavailable."""

    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.found_table = False
        self._in_target_table = False
        self._table_depth = 0
        self.main_rows: list[_ZsskTableRow] = []
        self.hidden_rows: dict[str, tuple[str, str]] = {}
        self.hidden_order: list[str] = []

        self._row_mode: str | None = None  # "main" | "hidden"
        self._cur_attrs: dict[str, str] = {}
        self._td_index = -1
        self._in_td = False
        self._td_bufs: list[list[str]] = []
        self._td2_first_buf: list[str] = []
        self._td2_first_done = False
        self._for_mobile_depth = 0
        self._nad_td_has_icon = False

        self._hidden_id = ""
        self._full_buf: list[str] = []
        self._info_buf: list[str] = []
        self._info_depth = 0
        self._skip_div_depth = 0

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        low = tag.lower()
        attr_map = {k.lower(): (v or "") for k, v in attrs}
        cls = attr_map.get("class", "")
        cls_tokens = set(cls.lower().split())

        if not self._in_target_table:
            if low == "table" and attr_map.get("id") == "exclusionsTable":
                self.found_table = True
                self._in_target_table = True
                self._table_depth = 1
            return

        if low == "table":
            self._table_depth += 1
            return

        if self._table_depth == 1 and low == "tr" and self._row_mode is None:
            rid = attr_map.get("id", "")
            if "main_row" in cls_tokens or _MAIN_ROW_IDX_RE.search(cls):
                self._row_mode = "main"
                self._cur_attrs = attr_map
                self._td_index = -1
                self._in_td = False
                self._td_bufs = []
                self._td2_first_buf = []
                self._td2_first_done = False
                self._for_mobile_depth = 0
                self._nad_td_has_icon = False
            elif "hidden_row" in cls_tokens or rid.lower().startswith("hidden_row"):
                self._row_mode = "hidden"
                self._hidden_id = rid or f"__hidden_{len(self.hidden_order)}"
                self._full_buf = []
                self._info_buf = []
                self._info_depth = 0
                self._skip_div_depth = 0
            return

        if self._row_mode == "main" and self._table_depth == 1:
            if low == "td":
                self._td_index += 1
                self._in_td = True
                self._td_bufs.append([])
            elif self._in_td:
                if self._td_index == 2:
                    if low == "br":
                        self._td2_first_done = True
                    elif low == "span" and "for-mobile-show" in cls_tokens:
                        self._for_mobile_depth += 1
                        self._td2_first_done = True
                    elif self._for_mobile_depth > 0 and low not in _VOID_HTML_TAGS:
                        self._for_mobile_depth += 1
                if self._td_index == 5 and low == "img":
                    src = attr_map.get("src", "").lower()
                    alt = normalize_sk(attr_map.get("alt", ""))
                    if "nad.svg" in src or "nahradna autobusova" in alt:
                        self._nad_td_has_icon = True
        elif self._row_mode == "hidden":
            if low in _BLOCK_HTML_TAGS:
                self._full_buf.append(" ")
                if self._table_depth == 1 and self._info_depth > 0 and self._skip_div_depth == 0:
                    self._info_buf.append(" ")
            if low == "div":
                if self._skip_div_depth > 0:
                    self._skip_div_depth += 1
                elif attr_map.get("id") == "userForm":
                    self._skip_div_depth = 1
                elif self._info_depth > 0:
                    self._info_depth += 1
                elif "info_na_web_wrapper" in cls_tokens:
                    self._info_depth = 1

    def handle_data(self, data: str) -> None:
        if not self._in_target_table or not data:
            return
        if self._row_mode == "main" and self._in_td and self._td_index >= 0:
            self._td_bufs[self._td_index].append(data)
            if self._td_index == 2 and not self._td2_first_done and self._for_mobile_depth == 0:
                self._td2_first_buf.append(data)
        elif self._row_mode == "hidden":
            self._full_buf.append(data)
            if self._table_depth == 1 and self._info_depth > 0 and self._skip_div_depth == 0:
                self._info_buf.append(data)

    def handle_endtag(self, tag: str) -> None:
        low = tag.lower()
        if not self._in_target_table or low in _VOID_HTML_TAGS:
            return
        if low == "table":
            self._table_depth -= 1
            if self._table_depth <= 0:
                self._in_target_table = False
            return

        if self._row_mode == "main" and self._table_depth == 1:
            if low == "span" and self._for_mobile_depth > 0:
                self._for_mobile_depth -= 1
            elif low == "td" and self._in_td:
                self._in_td = False
            elif low == "tr":
                td_texts = [_clean_html_text(" ".join(buf)) for buf in self._td_bufs]
                td2_first = _clean_html_text("".join(self._td2_first_buf))
                self.main_rows.append(
                    _ZsskTableRow(
                        row_idx=len(self.main_rows),
                        row_id=self._cur_attrs.get("id", ""),
                        onclick=self._cur_attrs.get("onclick", ""),
                        classes=self._cur_attrs.get("class", ""),
                        stanice_attr=self._cur_attrs.get("data-search-terms-stanice", ""),
                        vlaky_attr=self._cur_attrs.get("data-search-terms-vlaky", ""),
                        datum_attr=self._cur_attrs.get("data-search-terms-datum", ""),
                        td_texts=td_texts,
                        td2_first_text=td2_first,
                        nad_td_has_icon=self._nad_td_has_icon,
                    )
                )
                self._row_mode = None
        elif self._row_mode == "hidden":
            if low in _BLOCK_HTML_TAGS:
                self._full_buf.append(" ")
                if self._table_depth == 1 and self._info_depth > 0 and self._skip_div_depth == 0:
                    self._info_buf.append(" ")
            if low == "div":
                if self._skip_div_depth > 0:
                    self._skip_div_depth -= 1
                elif self._info_depth > 0:
                    self._info_depth -= 1
            elif low == "tr" and self._table_depth == 1:
                full_text = _clean_html_text("".join(self._full_buf))
                info_text = _clean_html_text("".join(self._info_buf))
                self.hidden_rows[self._hidden_id] = (full_text, info_text)
                self.hidden_order.append(self._hidden_id)
                self._row_mode = None


class _ZsskBlockParser(HTMLParser):
    """Stdlib HTMLParser for generic article/card fallback when #exclusionsTable is absent."""

    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self._skip_depth = 0
        self._depth = 0
        self._block_tag: str | None = None
        self._buf: list[str] = []
        self._links: list[str] = []
        self._headings: list[str] = []
        self._in_heading = False
        self._heading_buf: list[str] = []
        self.blocks: list[tuple[str, str, str]] = []

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        low = tag.lower()
        if low in _VOID_HTML_TAGS:
            return
        if self._skip_depth > 0:
            self._skip_depth += 1
            return
        if low in ("header", "nav", "footer", "script", "style"):
            self._skip_depth = 1
            return
        attr_map = dict(attrs)
        cls = (attr_map.get("class") or "").lower()
        if self._block_tag is None and (
            low == "article" or any(k in cls for k in ("card", "post", "vyluka-item", "closure-item"))
        ):
            self._block_tag = low
            self._depth = 1
            self._buf = []
            self._links = []
            self._headings = []
            return
        if self._block_tag is not None:
            if low == self._block_tag:
                self._depth += 1
            if low == "a" and attr_map.get("href"):
                self._links.append(attr_map["href"].strip())
            if low in ("h1", "h2", "h3", "h4", "strong"):
                self._in_heading = True
                self._heading_buf = []

    def handle_data(self, data: str) -> None:
        if self._skip_depth == 0 and self._block_tag is not None:
            self._buf.append(data)
            if self._in_heading:
                self._heading_buf.append(data)

    def handle_endtag(self, tag: str) -> None:
        low = tag.lower()
        if low in _VOID_HTML_TAGS:
            return
        if self._skip_depth > 0:
            self._skip_depth -= 1
            return
        if self._block_tag is None:
            return
        if self._in_heading and low in ("h1", "h2", "h3", "h4", "strong"):
            self._headings.append(_clean_html_text("".join(self._heading_buf)))
            self._in_heading = False
        if low == self._block_tag:
            self._depth -= 1
            if self._depth <= 0:
                text = _clean_html_text("".join(self._buf))
                href = self._links[0] if self._links else ""
                heading = self._headings[0] if self._headings else ""
                self.blocks.append((heading, text, href))
                self._block_tag = None


def _clean_html_text(text: str) -> str:
    unescaped = html_lib.unescape(text or "").replace("\xa0", " ")
    return re.sub(r"\s+", " ", unescaped).strip()


def _truncate_at_word(text: str, max_len: int = 380) -> str:
    if len(text) <= max_len:
        return text
    cut = text[: max_len - 1]
    if " " in cut[max_len // 2 :]:
        cut = cut.rsplit(" ", 1)[0]
    return cut.rstrip(" ,;:-–—.") + "…"


def _extract_zssk_table_bs4(html: str) -> tuple[list[_ZsskTableRow], dict[str, tuple[str, str]], list[str]] | None:
    from bs4 import BeautifulSoup

    soup = BeautifulSoup(html, "html.parser")
    table = soup.find("table", id="exclusionsTable")
    if table is None:
        return None

    main_rows: list[_ZsskTableRow] = []
    hidden_rows: dict[str, tuple[str, str]] = {}
    hidden_order: list[str] = []

    for tr in table.find_all("tr"):
        if tr.find_parent("table") != table:
            continue
        cls_list = tr.get("class") or []
        cls = " ".join(cls_list)
        cls_lower = {c.lower() for c in cls_list}
        rid = str(tr.get("id") or "")

        if "main_row" in cls_lower or _MAIN_ROW_IDX_RE.search(cls):
            tds = tr.find_all("td", recursive=False) or tr.find_all("td")
            td_texts = [_clean_html_text(td.get_text(" ", strip=True)) for td in tds]
            td2_first = ""
            if len(tds) > 2:
                parts: list[str] = []
                for s in tds[2].strings:
                    if s.find_parent(class_="for-mobile-show") is not None:
                        continue
                    cleaned_s = _clean_html_text(str(s))
                    if cleaned_s:
                        parts.append(cleaned_s)
                        break
                td2_first = parts[0] if parts else td_texts[2]
            nad_icon = False
            if len(tds) > 5:
                for img in tds[5].find_all("img"):
                    src = str(img.get("src") or "").lower()
                    alt = normalize_sk(str(img.get("alt") or ""))
                    if "nad.svg" in src or "nahradna autobusova" in alt:
                        nad_icon = True
                        break
            main_rows.append(
                _ZsskTableRow(
                    row_idx=len(main_rows),
                    row_id=rid,
                    onclick=str(tr.get("onclick") or ""),
                    classes=cls,
                    stanice_attr=str(tr.get("data-search-terms-stanice") or ""),
                    vlaky_attr=str(tr.get("data-search-terms-vlaky") or ""),
                    datum_attr=str(tr.get("data-search-terms-datum") or ""),
                    td_texts=td_texts,
                    td2_first_text=td2_first,
                    nad_td_has_icon=nad_icon,
                )
            )
        elif "hidden_row" in cls_lower or rid.lower().startswith("hidden_row"):
            full_text = _clean_html_text(tr.get_text(" ", strip=True))
            for user_form in tr.find_all(id="userForm"):
                user_form.decompose()
            for nested_tbl in tr.find_all("table"):
                nested_tbl.decompose()
            wrapper = tr.find(class_="info_na_web_wrapper")
            info_text = _clean_html_text(wrapper.get_text(" ", strip=True)) if wrapper is not None else ""
            hid_key = rid or f"__hidden_{len(hidden_order)}"
            hidden_rows[hid_key] = (full_text, info_text)
            hidden_order.append(hid_key)

    return main_rows, hidden_rows, hidden_order


def _clean_zssk_detail_text(raw_detail: str) -> str:
    text = re.sub(r"^Dôležité informácie\s*:\s*", "", _clean_html_text(raw_detail), flags=re.IGNORECASE).strip()
    if not text:
        return ""
    text = re.split(
        r"\b(?:Vlaky,\s*ktoré budú (?:nahradené(?:\s+NAD)?|odrieknuté)|Zastávky NAD|Cestovný poriadok NAD)\s*:",
        text,
        maxsplit=1,
        flags=re.IGNORECASE,
    )[0].strip()
    text = re.sub(
        r"\s*Za zníženie komfortu pri cestovaní[^.]*\.?\s*$",
        "",
        text,
        flags=re.IGNORECASE,
    ).strip()
    text = re.sub(r":\s*[·•]\s*", " ", text)
    text = re.sub(r"\s*[·•]\s*", ", ", text)
    text = re.sub(r"\b(\d{1,2}:\d{2})\s*hod\.?", r"\1", text, flags=re.IGNORECASE)
    text = re.sub(r"\s+", " ", text).strip()

    without_banner = re.sub(
        r"^(?:NÁSTUP A VÝSTUP NA OPAČNEJ STRANE|NÁHRADNÁ AUTOBUSOVÁ DOPRAVA|ZMENA ORGANIZÁCIE (?:\s*OSOBNEJ )?DOPRAVY)\s+.+?(?=(?:Pre spoľahlivejšiu|V dôsledku|Z prevádzkových|V čase|Dňa\b|$))",
        "",
        text,
        flags=re.IGNORECASE,
    ).strip()
    if without_banner:
        text = without_banner

    without_pr = re.sub(
        r"Pre spoľahlivejšiu a bezpečnejšiu (?:železničnú )?dopravu bude na trati .*?(?:prebiehať|pokračovať) úprava infraštruktúry\.\s*",
        "",
        text,
        flags=re.IGNORECASE,
    ).strip()
    if without_pr:
        text = without_pr

    text = re.sub(r"\s+([,.;:])", r"\1", text)
    return re.sub(r"\s+", " ", text).strip()


def _parse_zssk_exclusions_table_rows(
    main_rows: list[_ZsskTableRow],
    hidden_rows: dict[str, tuple[str, str]],
    hidden_order: list[str],
    base_url: str,
    generated_epoch_ms: int,
) -> list[dict[str, Any]]:
    today_sk = (
        datetime.fromtimestamp(generated_epoch_ms / 1000, tz=BRATISLAVA_TZ).date()
        if generated_epoch_ms > 0
        else datetime.now(tz=BRATISLAVA_TZ).date()
    )
    items: list[dict[str, Any]] = []
    seen_ids: set[str] = set()

    for pos, row in enumerate(main_rows):
        hidden_key: str | None = None
        m_click = _ONCLICK_HIDDEN_ROW_RE.search(row.onclick)
        if m_click and m_click.group(1) in hidden_rows:
            hidden_key = m_click.group(1)
        if hidden_key is None:
            m_cls = _MAIN_ROW_IDX_RE.search(row.classes)
            if m_cls:
                candidate_key = f"hidden_row{m_cls.group(1)}"
                if candidate_key in hidden_rows:
                    hidden_key = candidate_key
        if hidden_key is None and pos < len(hidden_order):
            hidden_key = hidden_order[pos]

        hidden_full_text, hidden_info_raw = hidden_rows.get(hidden_key, ("", "")) if hidden_key else ("", "")

        endpoints: list[str] = []
        seen_ep_norm: set[str] = set()
        raw_stations = [s.strip() for s in row.stanice_attr.split(",") if s.strip()]
        if not raw_stations:
            if row.td2_first_text:
                raw_stations.append(row.td2_first_text)
            if len(row.td_texts) > 3 and row.td_texts[3]:
                raw_stations.append(row.td_texts[3])
        for raw_st in raw_stations:
            expanded = expand_station_abbreviations(raw_st)
            norm_st = normalize_sk(expanded)
            if len(norm_st) >= 2 and norm_st not in seen_ep_norm:
                seen_ep_norm.add(norm_st)
                endpoints.append(expanded)

        trains_set: set[str] = set()
        for raw_tr in row.vlaky_attr.split(","):
            for m_tr in TRAIN_CODE_RE.finditer(raw_tr):
                trains_set.add(f"{m_tr.group(1).upper()} {m_tr.group(2)}")
        if not trains_set and hidden_full_text:
            for m_tr in TRAIN_CODE_RE.finditer(hidden_full_text):
                trains_set.add(f"{m_tr.group(1).upper()} {m_tr.group(2)}")
        trains = sorted(trains_set)

        td0_text = row.td_texts[0] if len(row.td_texts) > 0 else ""
        td1_text = row.td_texts[1] if len(row.td_texts) > 1 else ""
        td0_matches = list(_DATETIME_DMY_HM_RE.finditer(td0_text))
        td1_matches = list(_DATETIME_DMY_HM_RE.finditer(td1_text))

        start_dt: tuple[date, int, int] | None = None
        end_dt: tuple[date, int, int] | None = None
        if td0_matches:
            m0 = td0_matches[0]
            try:
                start_dt = (date(int(m0.group(3)), int(m0.group(2)), int(m0.group(1))), int(m0.group(4)), int(m0.group(5)))
            except ValueError:
                start_dt = None
        end_match = td1_matches[0] if td1_matches else (td0_matches[1] if len(td0_matches) > 1 else None)
        if end_match is not None:
            try:
                end_dt = (date(int(end_match.group(3)), int(end_match.group(2)), int(end_match.group(1))), int(end_match.group(4)), int(end_match.group(5)))
            except ValueError:
                end_dt = None

        parsed_dates: set[date] = set()
        for tok in row.datum_attr.split(","):
            tok_s = tok.strip()
            m_d = re.fullmatch(r"(\d{1,2})\.(\d{1,2})\.(\d{4})", tok_s)
            if m_d:
                try:
                    parsed_dates.add(date(int(m_d.group(3)), int(m_d.group(2)), int(m_d.group(1))))
                except ValueError:
                    pass

        if not parsed_dates and start_dt is not None:
            s_d = start_dt[0]
            e_d = end_dt[0] if end_dt is not None and end_dt[0] >= s_d else s_d
            cur_d = s_d
            while cur_d <= e_d and len(parsed_dates) < 400:
                parsed_dates.add(cur_d)
                cur_d += timedelta(days=1)

        if parsed_dates:
            sorted_date_objs = sorted(parsed_dates)
            sorted_dates = [d.isoformat() for d in sorted_date_objs]
            first_date_obj = sorted_date_objs[0]
            last_date_obj = sorted_date_objs[-1]
        elif start_dt is not None:
            first_date_obj = start_dt[0]
            last_date_obj = end_dt[0] if end_dt is not None else start_dt[0]
            sorted_dates = [first_date_obj.isoformat()]
        else:
            continue

        start_h, start_m = (start_dt[1], start_dt[2]) if start_dt is not None else (0, 0)
        end_h, end_m = (end_dt[1], end_dt[2]) if end_dt is not None else (23, 59)
        start_min = max(0, min(1440, start_h * 60 + start_m))
        end_min_exact = max(0, min(1440, end_h * 60 + end_m))
        end_min_eff = 1440 if (end_h == 23 and end_m == 59) else end_min_exact

        valid_from_ms = _epoch_ms(start_dt[0] if start_dt else first_date_obj, start_min)
        valid_until_ms = _epoch_ms(end_dt[0] if end_dt else last_date_obj, end_min_exact)

        if len(sorted_dates) > 60:
            cutoff_iso = (today_sk - timedelta(days=1)).isoformat()
            recent_dates = [d for d in sorted_dates if d >= cutoff_iso]
            window_dates = recent_dates[:60] if recent_dates else sorted_dates[:60]
        else:
            window_dates = sorted_dates

        first_iso = sorted_dates[0]
        last_iso = sorted_dates[-1]
        windows: list[dict[str, Any]] = []
        for d_iso in window_dates:
            if len(sorted_dates) == 1:
                w_start, w_end = start_min, max(start_min, end_min_eff)
            else:
                w_start = start_min if d_iso == first_iso else 0
                w_end = end_min_eff if d_iso == last_iso else 1440
            windows.append({"date": d_iso, "startMin": w_start, "endMin": max(w_start, w_end)})

        full_norm = normalize_sk(hidden_full_text)
        has_nad = row.nad_td_has_icon or "nahradna autobusova doprava (nad): ano" in full_norm

        detail_text = hidden_info_raw
        if not detail_text and hidden_full_text:
            m_after = re.search(r"Dôležité informácie\s*:\s*(.*)$", hidden_full_text, re.IGNORECASE)
            detail_text = m_after.group(1) if m_after else hidden_full_text
            detail_text = re.split(
                r"\bV NAD nie je možné zabezpečiť\b|\bBližšie informácie o preprave\b",
                detail_text,
                maxsplit=1,
            )[0]
        detail_text = _clean_zssk_detail_text(detail_text)
        detail_snippet = _truncate_at_word(detail_text, 380)

        detail_norm = normalize_sk(detail_text)
        if has_nad:
            severity = "NAD"
        elif "odriek" in detail_norm or "neprejazdn" in detail_norm:
            severity = "CANCELLED"
        else:
            severity = "INFO"

        section_label = " - ".join(endpoints) if endpoints else "Slovensko"
        if not detail_snippet:
            if severity == "NAD":
                detail_snippet = "Náhradná autobusová doprava (NAD)"
            elif severity == "CANCELLED":
                detail_snippet = "Odrieknuté vlaky"
            else:
                detail_snippet = "Zmena organizácie dopravy"

        summary_text = detail_snippet if detail_snippet.endswith("…") else f"{detail_snippet.rstrip('.')}."

        base_id = f"zssk_vyluky:{_slugify('-'.join(endpoints) or section_label)}:{first_iso}:{start_min}:{_slugify(severity)}"
        item_id = base_id
        if item_id in seen_ids:
            disambig = _slugify(f"{last_iso}-{trains[0] if trains else row.row_idx}")
            item_id = f"{base_id}:{disambig}"
        suffix = 2
        while item_id in seen_ids:
            item_id = f"{base_id}:{row.row_idx}_{suffix}"
            suffix += 1
        seen_ids.add(item_id)

        items.append(
            {
                "id": item_id,
                "carrier": "ZSSK Výluky",
                "severity": severity,
                "planned": True,
                "minorTrackWork": False,
                "text": summary_text,
                "endpoints": endpoints,
                "windows": windows,
                "validFromMs": valid_from_ms,
                "validUntilMs": valid_until_ms,
                "trains": trains,
                "epochMs": generated_epoch_ms,
                "link": base_url,
            }
        )

    return items


def parse_zssk_closures_html(
    html: str,
    base_url: str = ZSSK_CLOSURES_URL,
    generated_epoch_ms: int = 0,
) -> list[dict[str, Any]]:
    # Primary path: structured #exclusionsTable on live www.zssk.sk/vyluky/
    try:
        bs4_table = _extract_zssk_table_bs4(html)
    except ImportError:
        bs4_table = None

    if bs4_table is not None:
        main_rows, hidden_rows, hidden_order = bs4_table
        if main_rows:
            return _parse_zssk_exclusions_table_rows(main_rows, hidden_rows, hidden_order, base_url, generated_epoch_ms)
        return []

    table_parser = _ExclusionsTableParser()
    table_parser.feed(html)
    if table_parser.found_table:
        if table_parser.main_rows:
            return _parse_zssk_exclusions_table_rows(
                table_parser.main_rows,
                table_parser.hidden_rows,
                table_parser.hidden_order,
                base_url,
                generated_epoch_ms,
            )
        return []

    # Hardened fallback for article/card layouts (ignores header/nav/footer/script/style)
    raw_entries: list[tuple[str, str, str]] = []
    try:
        from bs4 import BeautifulSoup

        soup = BeautifulSoup(html, "html.parser")
        for chrome in soup.find_all(["header", "nav", "footer", "script", "style"]):
            chrome.decompose()
        candidates = soup.select("main article, article, .vyluka-item, .closure-item, .card, .post, main li")
        for el in candidates:
            raw_text = _clean_html_text(el.get_text(" ", strip=True))
            link_el = el.find("a", href=True)
            href = link_el["href"].strip() if link_el else ""
            heading_el = el.find(["h1", "h2", "h3", "h4", "strong"]) or link_el
            title = _clean_html_text(heading_el.get_text(" ", strip=True)) if heading_el else ""
            raw_entries.append((title, raw_text, href))
    except ImportError:
        p = _ZsskBlockParser()
        p.feed(html)
        raw_entries = p.blocks

    items: list[dict[str, Any]] = []
    seen: set[str] = set()
    closure_keywords = ("vyluk", "nad", "nahradn", "odrieknut", "obmedzen", "autobus")

    for title, raw_text, href in raw_entries:
        if len(raw_text) < 25 or len(raw_text) > 1200:
            continue
        norm_text = normalize_sk(raw_text)
        if not any(kw in norm_text for kw in closure_keywords):
            continue

        abs_link = urljoin(base_url, href) if href else base_url
        if href and href.startswith("#"):
            abs_link = base_url

        summary_text = raw_text if title in raw_text else f"{title}: {raw_text}".strip(": ")
        dedup_key = abs_link if abs_link != base_url else _slugify(summary_text)
        if dedup_key in seen:
            continue
        seen.add(dedup_key)

        trains = sorted({f"{m.group(1).upper()} {m.group(2)}" for m in TRAIN_CODE_RE.finditer(summary_text)})
        endpoints = _extract_zssk_endpoints(summary_text)
        windows, valid_from_ms, valid_until_ms = _extract_zssk_windows(summary_text)
        if not endpoints and not trains and valid_from_ms is None:
            continue

        severity = "CANCELLED" if ("odrieknut" in norm_text or "neprejazdn" in norm_text) else "NAD"
        item_id = f"zssk_vyluky:{_slugify(dedup_key)}:{valid_from_ms or 0}"

        items.append(
            {
                "id": item_id,
                "carrier": "ZSSK Výluky",
                "severity": severity,
                "planned": True,
                "minorTrackWork": False,
                "text": summary_text,
                "endpoints": endpoints,
                "windows": windows,
                "validFromMs": valid_from_ms,
                "validUntilMs": valid_until_ms,
                "trains": trains,
                "epochMs": generated_epoch_ms,
                "link": abs_link,
            }
        )

    return items


def _extract_zssk_endpoints(text: str) -> list[str]:
    stop_lookahead = (
        r"(?=\s+(?:od\s*:|do\s*:|dňa\b|dne\b|v\s+čase\b|v\s+dobe\b|pre\b|bude\b|budú\b|sú\b|"
        r"nahraden|náhradn|odrieknut|obmedzen|a\s+späť\b|do\s+odvolania|\bNAD\b)|[.,;(\n]|$)"
    )
    m = re.search(
        rf"(?:v\s+úseku|úsek|na\s+trati)\s+(.+?\s+[-–—]\s+.+?){stop_lookahead}",
        text,
        re.IGNORECASE,
    )
    if m:
        eps = extract_endpoints(m.group(1))
        if eps:
            return eps
    # Fallback: explicit "Station A - Station B" phrase
    m2 = re.search(
        rf"\b([A-ZÁČĎÉÍĹĽŇÓÔŔŠŤÚÝŽ][\w.\s-]{{2,28}})\s+[-–—]\s+([A-ZÁČĎÉÍĹĽŇÓÔŔŠŤÚÝŽ][\w.\s-]{{2,28}}?){stop_lookahead}",
        text,
    )
    if m2:
        return [expand_station_abbreviations(m2.group(1)), expand_station_abbreviations(m2.group(2))]
    return []


def _extract_zssk_windows(text: str) -> tuple[list[dict[str, Any]], int | None, int | None]:
    dates_found: list[date] = []
    for m in re.finditer(r"\b(\d{1,2})\.\s*(\d{1,2})\.\s*(20\d{2})\b", text):
        try:
            dates_found.append(date(int(m.group(3)), int(m.group(2)), int(m.group(1))))
        except ValueError:
            pass
    if not dates_found:
        return [], None, None

    start_d = min(dates_found)
    end_d = max(dates_found)
    if (end_d - start_d).days > 45:
        end_d = start_d

    time_matches = re.findall(r"\b(\d{1,2}:\d{2})\s*[-–—]\s*(\d{1,2}:\d{2})\b", text)
    if time_matches:
        s_min = parse_hhmm_to_min(time_matches[0][0]) or 0
        e_min = parse_hhmm_to_min(time_matches[0][1]) or 1440
    else:
        s_min, e_min = 0, 1440

    windows: list[dict[str, Any]] = []
    cur = start_d
    while cur <= end_d:
        windows.append({"date": cur.isoformat(), "startMin": s_min, "endMin": e_min})
        cur += timedelta(days=1)

    return windows, _epoch_ms(start_d, s_min), _epoch_ms(end_d, e_min)


def fetch_url_bytes(url: str) -> bytes:
    import requests

    resp = requests.get(url, timeout=HTTP_TIMEOUT_SEC, headers={"User-Agent": USER_AGENT})
    resp.raise_for_status()
    return resp.content


_SEVERITY_RANK: dict[str, int] = {"CANCELLED": 3, "NAD": 2, "INFO": 1}


def _endpoint_pair_key(item: dict[str, Any]) -> frozenset[str] | None:
    eps = [normalize_sk(e) for e in (item.get("endpoints") or []) if normalize_sk(e)]
    if len(eps) < 2:
        return None
    pair = frozenset(eps[:2])
    return pair if len(pair) == 2 else None


def _items_overlap_in_time(a: dict[str, Any], b: dict[str, Any]) -> bool:
    af, au = a.get("validFromMs"), a.get("validUntilMs")
    bf, bu = b.get("validFromMs"), b.get("validUntilMs")
    if isinstance(af, int) and isinstance(au, int) and isinstance(bf, int) and isinstance(bu, int):
        return af <= bu and au >= bf
    a_dates = {w.get("date") for w in (a.get("windows") or []) if w.get("date")}
    b_dates = {w.get("date") for w in (b.get("windows") or []) if w.get("date")}
    return bool(a_dates & b_dates)


def deduplicate_zsr_against_zssk(
    zssk_items: list[dict[str, Any]],
    zsr_items: list[dict[str, Any]],
) -> list[dict[str, Any]]:
    by_pair: dict[frozenset[str], list[dict[str, Any]]] = {}
    for item in zssk_items:
        key = _endpoint_pair_key(item)
        if key is not None:
            by_pair.setdefault(key, []).append(item)

    kept_zsr: list[dict[str, Any]] = []
    for zsr in zsr_items:
        key = _endpoint_pair_key(zsr)
        if key is None or key not in by_pair:
            kept_zsr.append(zsr)
            continue
        zsr_rank = _SEVERITY_RANK.get(str(zsr.get("severity") or ""), 0)
        superseded = any(
            _items_overlap_in_time(zsr, zssk)
            and zsr_rank <= _SEVERITY_RANK.get(str(zssk.get("severity") or ""), 0)
            for zssk in by_pair[key]
        )
        if not superseded:
            kept_zsr.append(zsr)
    return kept_zsr


def build_feed(
    local_zsr_pdfs: list[Path] | None = None,
    skip_network: bool = False,
) -> dict[str, Any]:
    now_ms = int(datetime.now(tz=BRATISLAVA_TZ).timestamp() * 1000)
    all_raw_rows: list[RawZsrRow] = []
    zssk_items: list[dict[str, Any]] = []
    sources_meta: list[dict[str, str]] = []

    for pdf_path in local_zsr_pdfs or []:
        pdf_bytes = pdf_path.read_bytes()
        extracted = extract_rows_from_zsr_pdf(pdf_bytes, source_url=ZSR_PLAN_URL)
        all_raw_rows.extend(extracted)
        sources_meta.append({"kind": "zsr_local_pdf", "path": str(pdf_path), "rows": str(len(extracted))})

    if not skip_network:
        try:
            plan_html = fetch_url_bytes(ZSR_PLAN_URL).decode("utf-8", errors="replace")
            weekly_pdfs = discover_zsr_weekly_pdf_urls(plan_html, ZSR_PLAN_URL)
            for pdf_url, label in weekly_pdfs[:4]:
                try:
                    pdf_bytes = fetch_url_bytes(pdf_url)
                    extracted = extract_rows_from_zsr_pdf(pdf_bytes, source_url=pdf_url)
                    all_raw_rows.extend(extracted)
                    sources_meta.append({"kind": "zsr_weekly_pdf", "label": label, "url": pdf_url, "rows": str(len(extracted))})
                except Exception as exc:
                    print(f"WARN: Failed ZSR PDF {pdf_url}: {exc}", file=sys.stderr)
        except Exception as exc:
            print(f"WARN: Failed ZSR plan page: {exc}", file=sys.stderr)

        try:
            zssk_html = fetch_url_bytes(ZSSK_CLOSURES_URL).decode("utf-8", errors="replace")
            zssk_items = parse_zssk_closures_html(zssk_html, ZSSK_CLOSURES_URL, now_ms)
            sources_meta.append({"kind": "zssk_vyluky", "url": ZSSK_CLOSURES_URL, "items": str(len(zssk_items))})
        except Exception as exc:
            print(f"WARN: Failed ZSSK vyluky page: {exc}", file=sys.stderr)

    zsr_items = deduplicate_zsr_against_zssk(zssk_items, process_zsr_rows(all_raw_rows, now_ms))
    combined_by_id: dict[str, dict[str, Any]] = {}
    for item in zssk_items + zsr_items:
        combined_by_id.setdefault(item["id"], item)

    sorted_items = sorted(
        combined_by_id.values(),
        key=lambda x: (x.get("validFromMs") or 0, x.get("severity") or "", x.get("id") or ""),
    )

    return {
        "schemaVersion": 1,
        "generatedAt": datetime.now(tz=BRATISLAVA_TZ).isoformat(),
        "sources": sources_meta,
        "items": sorted_items,
    }


def main() -> int:
    parser = argparse.ArgumentParser(description="Build planned_closures.json for Cmeliak.")
    parser.add_argument("--output", required=True, help="Output JSON file path.")
    parser.add_argument("--local-zsr-pdf", action="append", default=[], help="Local ZSR weekly PDF file path.")
    parser.add_argument("--skip-network", action="store_true", help="Skip network requests.")
    parser.add_argument("--allow-empty", action="store_true", help="Allow writing 0 items without exiting non-zero.")
    args = parser.parse_args()

    payload = build_feed(
        local_zsr_pdfs=[Path(p) for p in args.local_zsr_pdf],
        skip_network=args.skip_network,
    )
    out_path = Path(args.output)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"Wrote {len(payload['items'])} planned closure items to {out_path}")
    if not payload["items"] and not args.allow_empty:
        return 2
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
