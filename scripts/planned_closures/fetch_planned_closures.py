#!/usr/bin/env python3
"""Fetch and normalize ZSR weekly planned closures (PDF) and ZSSK public closures HTML into JSON."""

from __future__ import annotations

import argparse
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
from urllib.parse import urljoin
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
        elif nad_flag or is_measures:
            severity = "NAD"
        else:
            severity = "INFO"

        section_label = " - ".join(endpoints)
        if len(sorted_dates) == 1:
            date_span = format_date_sk(sorted_dates[0])
        else:
            date_span = f"{format_date_sk(sorted_dates[0])} - {format_date_sk(sorted_dates[-1])}"

        if rep.start_time and rep.end_time:
            time_span = f"{rep.start_time} - {rep.end_time}"
        elif rep.duration_min:
            time_span = f"trvanie {rep.duration_min} min"
        else:
            time_span = "celodenne"

        status_phrase = (
            "Neprejazdný úsek (plánovaná výluka)"
            if is_impassable
            else "Náhradná autobusová doprava (NAD)"
            if nad_flag
            else "Opatrenia v osobnej doprave"
            if is_measures
            else "Práce na trati bez NAD"
        )
        text_parts = [f"Plánovaná výluka {section_label} ({date_span}, {time_span})", status_phrase]
        if rep.purpose:
            text_parts.append(rep.purpose)
        if combined_notes:
            text_parts.append(combined_notes)
        if rep.until_date and rep.until_date not in date_span:
            text_parts.append(f"do {rep.until_date}")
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
        combined_norm = normalize_sk(f"{href_no_frag} {label}")
        if any(bad in combined_norm for bad in ("mesac", "rocn", "dvojrocn", "dlhodob")):
            continue
        is_weekly = any(ok in combined_norm for ok in ("tyzden", "tyzd", "povolene"))
        if not is_weekly:
            continue
        abs_url = urljoin(base_url, href_no_frag)
        if abs_url not in seen:
            seen.add(abs_url)
            results.append((abs_url, label or abs_url.rsplit("/", 1)[-1]))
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

        table_settings = {
            "vertical_strategy": "lines",
            "horizontal_strategy": "lines",
            "snap_tolerance": 3,
            "join_tolerance": 3,
        }

        for page in pdf.pages:
            tables = page.extract_tables(table_settings) or []
            for table in tables:
                col_map = _detect_column_map(table)
                for raw_row in table:
                    if not raw_row:
                        continue
                    cells = [clean_cell(c) for c in raw_row]
                    non_empty = [c for c in cells if c]
                    if not non_empty:
                        continue

                    first_norm = normalize_sk(cells[0])
                    if first_norm in ("p.c.", "p.č.", "pc", "") and any(
                        normalize_sk(c) in ("akcia", "etapa", "miesto konania", "od", "do") for c in cells
                    ):
                        continue
                    if len(non_empty) == 1 and len(non_empty[0]) <= 30 and not non_empty[0].isdigit():
                        current_region = non_empty[0]
                        continue

                    loc = _cell_at(cells, col_map.get("location", 3))
                    akcia = _cell_at(cells, col_map.get("akcia", 1))
                    etapa = _cell_at(cells, col_map.get("etapa", 2))
                    if not loc or normalize_sk(loc) == "miesto konania":
                        continue

                    purpose = _cell_at(cells, col_map.get("purpose", 5))
                    start_time = _cell_at(cells, col_map.get("start_time", 6))
                    end_time = _cell_at(cells, col_map.get("end_time", 7))
                    duration_min = _cell_at(cells, col_map.get("duration", 8))
                    until_date = _cell_at(cells, col_map.get("until", 16))
                    note = _cell_at(cells, col_map.get("note", 17))
                    nad = _cell_at(cells, col_map.get("nad", len(cells) - 1)).upper()

                    day_cols = col_map.get("day_cols") or list(range(9, min(16, len(cells))))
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


def _detect_column_map(table: list[list[Any]]) -> dict[str, Any]:
    col_map: dict[str, Any] = {}
    day_indices: list[int] = []
    for row in table[:3]:
        if not row:
            continue
        for idx, raw in enumerate(row):
            norm = normalize_sk(clean_cell(raw))
            if not norm:
                continue
            if norm == "akcia":
                col_map["akcia"] = idx
            elif norm == "etapa":
                col_map["etapa"] = idx
            elif "miesto konania" in norm:
                col_map["location"] = idx
            elif norm == "ucel":
                col_map["purpose"] = idx
            elif norm == "od":
                col_map["start_time"] = idx
            elif norm == "do" and "start_time" in col_map and idx == col_map["start_time"] + 1:
                col_map["end_time"] = idx
            elif norm in ("min.", "min"):
                col_map["duration"] = idx
            elif norm in ("po", "ut", "st", "št", "pi", "so", "ne"):
                if idx not in day_indices:
                    day_indices.append(idx)
            elif norm == "do" and idx >= 12:
                col_map["until"] = idx
            elif "poznamka" in norm:
                col_map["note"] = idx
            elif norm == "nad":
                col_map["nad"] = idx
    if len(day_indices) == 7:
        col_map["day_cols"] = sorted(day_indices)
    return col_map


class _ZsskBlockParser(HTMLParser):
    def __init__(self) -> None:
        super().__init__()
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
        attr_map = dict(attrs)
        cls = (attr_map.get("class") or "").lower()
        if self._block_tag is None and (
            low == "article" or any(k in cls for k in ("card", "post", "vyluka", "closure"))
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
        if self._block_tag is not None:
            self._buf.append(data)
            if self._in_heading:
                self._heading_buf.append(data)

    def handle_endtag(self, tag: str) -> None:
        low = tag.lower()
        if self._block_tag is None:
            return
        if self._in_heading and low in ("h1", "h2", "h3", "h4", "strong"):
            self._headings.append(re.sub(r"\s+", " ", "".join(self._heading_buf)).strip())
            self._in_heading = False
        if low == self._block_tag:
            self._depth -= 1
            if self._depth <= 0:
                text = re.sub(r"\s+", " ", "".join(self._buf)).strip()
                href = self._links[0] if self._links else ""
                heading = self._headings[0] if self._headings else ""
                self.blocks.append((heading, text, href))
                self._block_tag = None


def parse_zssk_closures_html(
    html: str,
    base_url: str = ZSSK_CLOSURES_URL,
    generated_epoch_ms: int = 0,
) -> list[dict[str, Any]]:
    raw_entries: list[tuple[str, str, str]] = []
    try:
        from bs4 import BeautifulSoup

        soup = BeautifulSoup(html, "html.parser")
        candidates = soup.select("article, .vyluka-item, .closure-item, .card, .post, main li")
        if not candidates:
            candidates = soup.find_all(["article", "li", "div"], limit=150)
        for el in candidates:
            raw_text = re.sub(r"\s+", " ", el.get_text(" ", strip=True)).strip()
            link_el = el.find("a", href=True)
            href = link_el["href"].strip() if link_el else ""
            heading_el = el.find(["h1", "h2", "h3", "h4", "strong"]) or link_el
            title = re.sub(r"\s+", " ", heading_el.get_text(" ", strip=True)).strip() if heading_el else ""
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

    zsr_items = process_zsr_rows(all_raw_rows, now_ms)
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
