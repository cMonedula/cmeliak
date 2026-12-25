#!/usr/bin/env python3
"""Build offline Czech basemap regions, Slovakia outer outline, and Czech OSM rail network JSON assets.

Outputs written to app/src/main/assets/:
  - cz_regions.json         (14 Czech kraje, same schema as sk_regions.json)
  - sk_country_outline.json (Slovakia outer border for CZ-only map mode)
  - cz_rail_network.json    (quantized OSM rail graph, same schema as sk_rail_network.json)
"""

from __future__ import annotations

import io
import json
import math
import sys
import tempfile
import time
import zipfile
from collections import defaultdict
from pathlib import Path

import requests

ROOT = Path(__file__).resolve().parent.parent
ASSETS_DIR = ROOT / "app" / "src" / "main" / "assets"

CZE_ADM1_API_URL = "https://www.geoboundaries.org/api/current/gbOpen/CZE/ADM1/"
SVK_ADM0_API_URL = "https://www.geoboundaries.org/api/current/gbOpen/SVK/ADM0/"
HDX_CZE_RAIL_ZIP_URL = (
    "https://production-raw-data-api.s3.amazonaws.com/ISO3/CZE/railways/hotosm_cze_railways_osm_geojson.zip"
)
OVERPASS_ENDPOINTS = [
    "https://overpass-api.de/api/interpreter",
    "https://overpass.kumi.systems/api/interpreter",
    "https://overpass.private.coffee/api/interpreter",
    "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
]
CZ_BORDER_BUFFER_KM = 38.0
CZ_BORDER_TILES: list[tuple[str, tuple[float, float, float, float]]] = [
    ("w_de", (49.05, 11.55, 50.75, 13.00)),
    ("sw_de_at", (48.18, 12.50, 49.35, 15.00)),
    ("s_at", (48.28, 14.80, 49.08, 17.20)),
    ("nw_de", (50.25, 12.00, 51.42, 15.15)),
    ("n_pl", (50.00, 14.85, 51.30, 17.20)),
    ("ne_pl", (49.40, 16.95, 50.65, 19.35)),
]
KM_PER_DEG_LAT = 111.132
KM_PER_DEG_LON = 111.320 * math.cos(math.radians(49.8))


class CzBorderDistance:
    """Fast point-in-polygon and distance-outside-Czechia evaluator matching BackgroundRailFade.kt."""

    def __init__(self, regions_json: dict) -> None:
        self._rings: list[tuple[list[tuple[float, float]], float, float, float, float, list[tuple[int, int, float, float, float, float]]]] = []
        g_min_lon = g_min_lat = float("inf")
        g_max_lon = g_max_lat = float("-inf")
        chunk_size = 32
        for region in regions_json.get("regions", []):
            for raw_ring in region.get("polygons", []):
                if len(raw_ring) < 3:
                    continue
                verts = [(float(p[0]), float(p[1])) for p in raw_ring]  # (lon, lat)
                r_min_lon = min(v[0] for v in verts)
                r_max_lon = max(v[0] for v in verts)
                r_min_lat = min(v[1] for v in verts)
                r_max_lat = max(v[1] for v in verts)
                n = len(verts)
                chunks = []
                start = 0
                while start < n:
                    end = min(start + chunk_size, n)
                    c_min_lon = c_min_lat = float("inf")
                    c_max_lon = c_max_lat = float("-inf")
                    for i in range(start, end):
                        a = verts[i]
                        b = verts[(i + 1) % n]
                        c_min_lon = min(c_min_lon, a[0], b[0])
                        c_max_lon = max(c_max_lon, a[0], b[0])
                        c_min_lat = min(c_min_lat, a[1], b[1])
                        c_max_lat = max(c_max_lat, a[1], b[1])
                    chunks.append((start, end, c_min_lon, c_max_lon, c_min_lat, c_max_lat))
                    start = end
                g_min_lon = min(g_min_lon, r_min_lon)
                g_max_lon = max(g_max_lon, r_max_lon)
                g_min_lat = min(g_min_lat, r_min_lat)
                g_max_lat = max(g_max_lat, r_max_lat)
                self._rings.append((verts, r_min_lon, r_max_lon, r_min_lat, r_max_lat, chunks))
        self._g_bbox = (g_min_lon, g_max_lon, g_min_lat, g_max_lat)

    @staticmethod
    def _bbox_dist_km(lat: float, lon: float, min_lon: float, max_lon: float, min_lat: float, max_lat: float) -> float:
        d_lon = max(0.0, max(min_lon - lon, lon - max_lon)) * KM_PER_DEG_LON
        d_lat = max(0.0, max(min_lat - lat, lat - max_lat)) * KM_PER_DEG_LAT
        return math.hypot(d_lon, d_lat)

    @staticmethod
    def _point_in_ring(lon: float, lat: float, ring: list[tuple[float, float]]) -> bool:
        inside = False
        j = len(ring) - 1
        for i in range(len(ring)):
            xi, yi = ring[i]
            xj, yj = ring[j]
            if ((yi > lat) != (yj > lat)) and (lon < (xj - xi) * (lat - yi) / (yj - yi) + xi):
                inside = not inside
            j = i
        return inside

    def is_inside(self, lat: float, lon: float) -> bool:
        g_min_lon, g_max_lon, g_min_lat, g_max_lat = self._g_bbox
        if lon < g_min_lon or lon > g_max_lon or lat < g_min_lat or lat > g_max_lat:
            return False
        for verts, r_min_lon, r_max_lon, r_min_lat, r_max_lat, _ in self._rings:
            if lon < r_min_lon or lon > r_max_lon or lat < r_min_lat or lat > r_max_lat:
                continue
            if self._point_in_ring(lon, lat, verts):
                return True
        return False

    def distance_outside_km(self, lat: float, lon: float, max_search_km: float = CZ_BORDER_BUFFER_KM) -> float:
        if self.is_inside(lat, lon):
            return 0.0
        if self._bbox_dist_km(lat, lon, *self._g_bbox) >= max_search_km:
            return max_search_km
        best = max_search_km
        for verts, r_min_lon, r_max_lon, r_min_lat, r_max_lat, chunks in self._rings:
            if self._bbox_dist_km(lat, lon, r_min_lon, r_max_lon, r_min_lat, r_max_lat) >= best:
                continue
            n = len(verts)
            for start, end, c_min_lon, c_max_lon, c_min_lat, c_max_lat in chunks:
                if self._bbox_dist_km(lat, lon, c_min_lon, c_max_lon, c_min_lat, c_max_lat) >= best:
                    continue
                for i in range(start, end):
                    x1, y1 = verts[i]
                    x2, y2 = verts[(i + 1) % n]
                    px = (lon - x1) * KM_PER_DEG_LON
                    py = (lat - y1) * KM_PER_DEG_LAT
                    bx = (x2 - x1) * KM_PER_DEG_LON
                    by = (y2 - y1) * KM_PER_DEG_LAT
                    lsq = bx * bx + by * by
                    t = 0.0 if lsq < 1e-12 else max(0.0, min(1.0, (px * bx + py * by) / lsq))
                    d = math.hypot(px - t * bx, py - t * by)
                    if d < best:
                        best = d
        return best


def clip_border_way(
    pts: list[tuple[float, float]],
    border: CzBorderDistance,
    max_outside_km: float = CZ_BORDER_BUFFER_KM,
    interior_pad: int = 2,
) -> list[list[tuple[float, float]]]:
    """Keep contiguous sub-polylines outside Czechia (<= max_outside_km) plus adjacent interior vertices."""
    if len(pts) < 2:
        return []
    dists = [border.distance_outside_km(lat, lon, max_outside_km + 0.1) for lat, lon in pts]
    keep = [False] * len(pts)
    for i, d in enumerate(dists):
        if 0.0 < d <= max_outside_km:
            keep[i] = True
            # Preserve nearby interior vertices so border-crossing tracks snap onto HOTOSM CZ tracks
            for j in range(max(0, i - interior_pad), min(len(pts), i + interior_pad + 1)):
                if dists[j] == 0.0:
                    keep[j] = True
    out: list[list[tuple[float, float]]] = []
    cur: list[tuple[float, float]] = []
    for pt, k in zip(pts, keep):
        if k:
            cur.append(pt)
        else:
            if len(cur) >= 2:
                out.append(cur)
            cur = []
    if len(cur) >= 2:
        out.append(cur)
    return out


def load_sk_border_ways(border: CzBorderDistance) -> list[list[tuple[float, float]]]:
    sk_path = ASSETS_DIR / "sk_rail_network.json"
    if not sk_path.exists():
        print(f"Warning: {sk_path} not found; skipping SK border rail strip")
        return []
    sk = json.loads(sk_path.read_text(encoding="utf-8"))
    nodes = sk["nodes"]
    n_pts = [(nodes[i] / 10_000.0, nodes[i + 1] / 10_000.0) for i in range(0, len(nodes), 2)]
    clipped: list[list[tuple[float, float]]] = []
    for e in sk["edges"]:
        u, v = e[0], e[1]
        mids = e[4]
        pts = [n_pts[u]]
        for k in range(0, len(mids), 2):
            pts.append((mids[k] / 10_000.0, mids[k + 1] / 10_000.0))
        pts.append(n_pts[v])
        clipped.extend(clip_border_way(pts, border))
    print(f"Loaded {len(clipped)} clipped SK border rail segments from {sk_path.name}", flush=True)
    return clipped


def fetch_overpass_border_ways(border: CzBorderDistance) -> list[list[tuple[float, float]]]:
    cache_path = Path(tempfile.gettempdir()) / "cz_border_osm_cache.json"
    cache: dict[str, list[list[list[float]]]] = {}
    if cache_path.exists():
        try:
            cache = json.loads(cache_path.read_text(encoding="utf-8"))
        except Exception:
            cache = {}

    headers = {
        "User-Agent": "CmeliakMapAssetBuilder/1.0 (+https://github.com/cMonedula/cmeliak)",
        "Accept": "application/json",
    }
    raw_ways: list[list[tuple[float, float]]] = []
    dirty = False

    for tile_idx, (tile_name, (s, w, n, e)) in enumerate(CZ_BORDER_TILES):
        if tile_name in cache:
            tile_ways = cache[tile_name]
            print(f"  tile {tile_name}: using cache ({len(tile_ways)} ways)", flush=True)
        else:
            if tile_idx > 0 and dirty:
                time.sleep(1.5)
            query = (
                "[out:json][timeout:60];\n"
                "(\n"
                f'  way["railway"="rail"]["usage"="main"]["service"!~"."]({s},{w},{n},{e});\n'
                f'  way["railway"="rail"]["usage"="branch"]["service"!~"."]({s},{w},{n},{e});\n'
                ");\n"
                "out geom;"
            )
            fetched: list[list[list[float]]] | None = None
            errors: list[str] = []
            # Rotate start endpoint across tiles to spread load politely
            for offset in range(len(OVERPASS_ENDPOINTS)):
                ep = OVERPASS_ENDPOINTS[(tile_idx + offset) % len(OVERPASS_ENDPOINTS)]
                try:
                    print(f"  tile {tile_name}: querying {ep} ...", flush=True)
                    resp = requests.post(ep, data={"data": query}, headers=headers, timeout=75)
                    if resp.status_code != 200:
                        msg = f"{ep} -> HTTP {resp.status_code}: {resp.text[:160].strip()}"
                        print(f"    failed: {msg}", flush=True)
                        errors.append(msg)
                        continue
                    data = resp.json()
                    tile_ways_out: list[list[list[float]]] = []
                    for el in data.get("elements", []):
                        if el.get("type") != "way":
                            continue
                        geom = el.get("geometry") or []
                        if len(geom) >= 2:
                            tile_ways_out.append([[float(p["lat"]), float(p["lon"])] for p in geom])
                    fetched = tile_ways_out
                    print(f"    ok: {len(fetched)} ways", flush=True)
                    break
                except Exception as exc:
                    msg = f"{ep} -> {exc}"
                    print(f"    failed: {msg}", flush=True)
                    errors.append(msg)
            if fetched is None:
                raise RuntimeError(
                    f"Failed to fetch Overpass border tile '{tile_name}' from all endpoints: {'; '.join(errors)}"
                )
            cache[tile_name] = fetched
            dirty = True
            cache_path.write_text(json.dumps(cache), encoding="utf-8")
            tile_ways = fetched

        for tw in tile_ways:
            pts = [(float(p[0]), float(p[1])) for p in tw]
            raw_ways.extend(clip_border_way(pts, border))

    print(f"Loaded {len(raw_ways)} clipped DE/AT/PL border rail segments", flush=True)
    return raw_ways


def http_get_json(urls: list[str], timeout: int = 60) -> dict:
    last_err: Exception | None = None
    for url in urls:
        try:
            print(f"Fetching {url} ...")
            resp = requests.get(
                url,
                headers={"User-Agent": "CmeliakMapAssetBuilder/1.0"},
                timeout=timeout,
            )
            resp.raise_for_status()
            return resp.json()
        except Exception as exc:
            print(f"  failed: {exc}")
            last_err = exc
    raise RuntimeError(f"All URLs failed: {urls}") from last_err


def fetch_geoboundaries_geojson(api_url: str, timeout: int = 60) -> dict:
    meta = http_get_json([api_url], timeout=timeout)
    dl_url = meta.get("simplifiedGeometryGeoJSON") or meta.get("gjDownloadURL")
    if not dl_url:
        raise RuntimeError(f"GeoBoundaries metadata missing GeoJSON URL: {api_url}")
    return http_get_json([dl_url], timeout=timeout)


def point_line_dist(px: float, py: float, ax: float, ay: float, bx: float, by: float) -> float:
    dx = bx - ax
    dy = by - ay
    lsq = dx * dx + dy * dy
    if lsq < 1e-18:
        return math.hypot(px - ax, py - ay)
    t = max(0.0, min(1.0, ((px - ax) * dx + (py - ay) * dy) / lsq))
    return math.hypot(px - (ax + t * dx), py - (ay + t * dy))


def dp_simplify(pts: list[tuple[float, float]], eps: float) -> list[tuple[float, float]]:
    n = len(pts)
    if n <= 2 or eps <= 0.0:
        return pts
    keep = [False] * n
    keep[0] = True
    keep[n - 1] = True
    stack = [(0, n - 1)]
    while stack:
        lo, hi = stack.pop()
        if hi - lo <= 1:
            continue
        ax, ay = pts[lo]
        bx, by = pts[hi]
        max_d = -1.0
        max_idx = -1
        for i in range(lo + 1, hi):
            d = point_line_dist(pts[i][0], pts[i][1], ax, ay, bx, by)
            if d > max_d:
                max_d = d
                max_idx = i
        if max_d > eps and max_idx > lo:
            keep[max_idx] = True
            stack.append((lo, max_idx))
            stack.append((max_idx, hi))
    return [pts[i] for i in range(n) if keep[i]]


def simplify_ring(ring: list[list[float]], eps: float, decimals: int = 3) -> list[list[float]]:
    pts = [(float(p[0]), float(p[1])) for p in ring]
    if len(pts) >= 2 and pts[0] == pts[-1]:
        pts = pts[:-1]
    if len(pts) < 3:
        return []
    # Split closed ring at farthest vertex from index 0 for symmetric simplification
    x0, y0 = pts[0]
    far_idx = max(range(1, len(pts)), key=lambda i: (pts[i][0] - x0) ** 2 + (pts[i][1] - y0) ** 2)
    h1 = dp_simplify(pts[: far_idx + 1], eps)
    h2 = dp_simplify(pts[far_idx:] + [pts[0]], eps)
    merged = h1[:-1] + h2[:-1]
    out: list[list[float]] = []
    for lon, lat in merged:
        pt = [round(lon, decimals), round(lat, decimals)]
        if not out or out[-1] != pt:
            out.append(pt)
    if len(out) >= 2 and out[0] == out[-1]:
        out.pop()
    return out if len(out) >= 3 else []


def extract_outer_rings(geometry: dict) -> list[list[list[float]]]:
    gtype = geometry.get("type")
    coords = geometry.get("coordinates", [])
    if gtype == "Polygon":
        return [coords[0]] if coords else []
    if gtype == "MultiPolygon":
        return [poly[0] for poly in coords if poly]
    return []


def build_cz_regions() -> Path:
    gj = fetch_geoboundaries_geojson(CZE_ADM1_API_URL)
    features = gj.get("features", [])
    regions = []
    for feat in features:
        props = feat.get("properties") or {}
        name = str(props.get("shapeName") or props.get("name") or "").strip()
        geom = feat.get("geometry") or {}
        raw_rings = extract_outer_rings(geom)
        rings = []
        for rr in raw_rings:
            sr = simplify_ring(rr, eps=0.004, decimals=3)
            if sr:
                rings.append(sr)
        if name and rings:
            regions.append({"name": name, "polygons": rings})
    if len(regions) < 14:
        raise RuntimeError(f"Expected 14 Czech regions, got {len(regions)}")
    # If file is larger than budget, simplify slightly harder
    out_path = ASSETS_DIR / "cz_regions.json"
    text = json.dumps({"regions": regions}, ensure_ascii=False, separators=(",", ":"))
    if len(text.encode("utf-8")) > 115_000:
        regions_tight = []
        for feat in features:
            props = feat.get("properties") or {}
            name = str(props.get("shapeName") or props.get("name") or "").strip()
            rings = [sr for rr in extract_outer_rings(feat.get("geometry") or {}) if (sr := simplify_ring(rr, eps=0.008, decimals=3))]
            if name and rings:
                regions_tight.append({"name": name, "polygons": rings})
        regions = regions_tight
        text = json.dumps({"regions": regions}, ensure_ascii=False, separators=(",", ":"))
    out_path.write_text(text, encoding="utf-8")
    total_pts = sum(len(p) for r in regions for p in r["polygons"])
    print(f"Wrote {out_path.name}: {len(regions)} regions, {total_pts} pts, {len(text.encode('utf-8')):,} B")
    return out_path


def build_sk_outline() -> Path:
    gj = fetch_geoboundaries_geojson(SVK_ADM0_API_URL)
    features = gj.get("features", [])
    raw_rings = []
    for feat in features:
        raw_rings.extend(extract_outer_rings(feat.get("geometry") or {}))
    # Pick largest outer ring (mainland Slovakia)
    raw_rings.sort(key=len, reverse=True)
    rings = []
    for rr in raw_rings[:1]:
        sr = simplify_ring(rr, eps=0.015, decimals=3)
        if sr:
            rings.append(sr)
    if not rings:
        raise RuntimeError("No Slovakia ADM0 ring extracted")
    payload = {"code": "SK", "name": "Slovensko", "polygons": rings}
    text = json.dumps(payload, ensure_ascii=False, separators=(",", ":"))
    out_path = ASSETS_DIR / "sk_country_outline.json"
    out_path.write_text(text, encoding="utf-8")
    print(f"Wrote {out_path.name}: {sum(len(r) for r in rings)} pts, {len(text.encode('utf-8')):,} B")
    return out_path


def haversine_m(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    r = 6_371_000.0
    p1 = math.radians(lat1)
    p2 = math.radians(lat2)
    dp = math.radians(lat2 - lat1)
    dl = math.radians(lon2 - lon1)
    a = math.sin(dp * 0.5) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl * 0.5) ** 2
    return 2.0 * r * math.asin(min(1.0, math.sqrt(a)))


def polyline_len_m(pts: list[tuple[float, float]]) -> int:
    total = 0.0
    for i in range(len(pts) - 1):
        total += haversine_m(pts[i][0], pts[i][1], pts[i + 1][0], pts[i + 1][1])
    return int(round(total))


def build_graph_from_ways(
    ways: list[list[tuple[float, float]]],
    snap_deg: float,
    dp_eps: float,
    min_spur_m: float = 2_500.0,
    min_component_m: float = 10_000.0,
    border: CzBorderDistance | None = None,
    min_border_component_m: float = 4_000.0,
) -> dict:
    # Snap raw OSM points to a coarse grid so parallel double tracks / station yards merge cleanly
    cell_sums: dict[tuple[int, int], list[float]] = {}
    grid_lat = snap_deg
    grid_lon = snap_deg * 1.55  # compensate cos(49.8 deg)

    def cell_key(lat: float, lon: float) -> tuple[int, int]:
        return (int(math.floor(lat / grid_lat)), int(math.floor(lon / grid_lon)))

    snapped_ways: list[list[tuple[int, int]]] = []
    for way in ways:
        seq: list[tuple[int, int]] = []
        for lat, lon in way:
            k = cell_key(lat, lon)
            if k not in cell_sums:
                cell_sums[k] = [lat, lon, 1.0]
            else:
                cell_sums[k][0] += lat
                cell_sums[k][1] += lon
                cell_sums[k][2] += 1.0
            if not seq or seq[-1] != k:
                seq.append(k)
        if len(seq) >= 2:
            snapped_ways.append(seq)

    cell_pos: dict[tuple[int, int], tuple[float, float]] = {
        k: (s[0] / s[2], s[1] / s[2]) for k, s in cell_sums.items()
    }

    # Build undirected deduplicated primitive edges between snapped cells
    adj: dict[tuple[int, int], set[tuple[int, int]]] = defaultdict(set)
    for seq in snapped_ways:
        for i in range(len(seq) - 1):
            a, b = seq[i], seq[i + 1]
            if a == b:
                continue
            adj[a].add(b)
            adj[b].add(a)

    # Iteratively prune short dead-end sidings / industrial spurs (<= min_spur_m)
    def contract_and_measure() -> list[list[tuple[int, int]]]:
        visited: set[tuple[tuple[int, int], tuple[int, int]]] = set()

        def ek(a: tuple[int, int], b: tuple[int, int]) -> tuple[tuple[int, int], tuple[int, int]]:
            return (a, b) if a <= b else (b, a)

        chains: list[list[tuple[int, int]]] = []
        junctions = [n for n, nbrs in adj.items() if len(nbrs) != 2 and len(nbrs) > 0]
        for start in junctions:
            for nxt in list(adj[start]):
                if ek(start, nxt) in visited:
                    continue
                chain = [start, nxt]
                visited.add(ek(start, nxt))
                prev, cur = start, nxt
                while len(adj[cur]) == 2:
                    nbs = adj[cur]
                    cand = next(x for x in nbs if x != prev)
                    if ek(cur, cand) in visited:
                        break
                    visited.add(ek(cur, cand))
                    chain.append(cand)
                    prev, cur = cur, cand
                chains.append(chain)

        for start, nbrs in adj.items():
            if len(nbrs) != 2:
                continue
            for nxt in list(nbrs):
                if ek(start, nxt) in visited:
                    continue
                chain = [start, nxt]
                visited.add(ek(start, nxt))
                prev, cur = start, nxt
                while True:
                    nbs = [x for x in adj[cur] if x != prev]
                    if not nbs:
                        break
                    cand = nbs[0]
                    if ek(cur, cand) in visited:
                        break
                    visited.add(ek(cur, cand))
                    chain.append(cand)
                    prev, cur = cur, cand
                    if cur == start:
                        break
                chains.append(chain)
        return chains

    for _ in range(3):
        chains = contract_and_measure()
        removed_any = False
        for chain in chains:
            u_deg = len(adj[chain[0]])
            v_deg = len(adj[chain[-1]])
            if u_deg == 1 or v_deg == 1:
                pts = [cell_pos[c] for c in chain]
                lm = polyline_len_m(pts)
                if lm < min_spur_m:
                    for i in range(len(chain) - 1):
                        a, b = chain[i], chain[i + 1]
                        adj[a].discard(b)
                        adj[b].discard(a)
                    removed_any = True
        if not removed_any:
            break

    # Remove tiny isolated rail fragments (industrial yards disconnected from main network)
    comp_seen: set[tuple[int, int]] = set()
    for node in list(adj.keys()):
        if node in comp_seen or not adj[node]:
            continue
        stack = [node]
        comp_nodes: list[tuple[int, int]] = []
        comp_seen.add(node)
        total_len = 0.0
        has_exterior = False
        while stack:
            cur = stack.pop()
            comp_nodes.append(cur)
            lat1, lon1 = cell_pos[cur]
            if border is not None and not has_exterior and not border.is_inside(lat1, lon1):
                has_exterior = True
            for nb in adj[cur]:
                lat2, lon2 = cell_pos[nb]
                if cur < nb:
                    total_len += haversine_m(lat1, lon1, lat2, lon2)
                if nb not in comp_seen:
                    comp_seen.add(nb)
                    stack.append(nb)
        threshold = min_border_component_m if has_exterior else min_component_m
        if total_len < threshold:
            for cn in comp_nodes:
                adj[cn].clear()

    raw_edges = contract_and_measure()

    # Assign compact node IDs only to endpoints of contracted edges
    node_id_map: dict[tuple[int, int], int] = {}
    nodes_flat: list[int] = []

    def get_nid(cell: tuple[int, int]) -> int:
        nid = node_id_map.get(cell)
        if nid is not None:
            return nid
        lat, lon = cell_pos[cell]
        nid = len(nodes_flat) // 2
        node_id_map[cell] = nid
        nodes_flat.append(int(round(lat * 10_000)))
        nodes_flat.append(int(round(lon * 10_000)))
        return nid

    edges_out: list[list] = []
    for chain in raw_edges:
        pts = [cell_pos[c] for c in chain]
        u = get_nid(chain[0])
        v = get_nid(chain[-1])
        len_m = polyline_len_m(pts)
        simp = dp_simplify(pts, dp_eps)
        mids: list[int] = []
        for lat, lon in simp[1:-1]:
            mids.append(int(round(lat * 10_000)))
            mids.append(int(round(lon * 10_000)))
        edges_out.append([u, v, len_m, 1, mids])

    return {
        "v": 1,
        "source": "OpenStreetMap contributors (ODbL)",
        "nodes": nodes_flat,
        "edges": edges_out,
    }


def build_cz_rail_network() -> Path:
    cache_zip = Path(tempfile.gettempdir()) / "hotosm_cze_railways_osm_geojson.zip"
    if not cache_zip.exists() or cache_zip.stat().st_size < 1_000_000:
        print(f"Downloading {HDX_CZE_RAIL_ZIP_URL} ...", flush=True)
        resp = requests.get(
            HDX_CZE_RAIL_ZIP_URL,
            headers={"User-Agent": "CmeliakMapAssetBuilder/1.0"},
            timeout=120,
        )
        resp.raise_for_status()
        cache_zip.write_bytes(resp.content)
        print(f"  saved {cache_zip} ({cache_zip.stat().st_size:,} B)", flush=True)
    else:
        print(f"Using cached {cache_zip} ({cache_zip.stat().st_size:,} B)", flush=True)

    with zipfile.ZipFile(cache_zip) as zf:
        gj = json.loads(zf.read("railways.geojson").decode("utf-8"))

    ways: list[list[tuple[float, float]]] = []
    for feat in gj.get("features", []):
        props = feat.get("properties") or {}
        if props.get("railway") != "rail":
            continue
        geom = feat.get("geometry") or {}
        gtype = geom.get("type")
        coords = geom.get("coordinates") or []
        if gtype == "LineString" and len(coords) >= 2:
            ways.append([(float(p[1]), float(p[0])) for p in coords])
        elif gtype == "MultiLineString":
            for part in coords:
                if len(part) >= 2:
                    ways.append([(float(p[1]), float(p[0])) for p in part])

    if len(ways) < 5000:
        raise RuntimeError(f"Expected >= 5000 Czech rail ways from HDX OSM, got {len(ways)}")
    print(f"Loaded {len(ways)} OSM Czech interior rail ways", flush=True)

    cz_regions_path = ASSETS_DIR / "cz_regions.json"
    if not cz_regions_path.exists():
        raise RuntimeError(f"Missing {cz_regions_path}; run without --rail-only first")
    border = CzBorderDistance(json.loads(cz_regions_path.read_text(encoding="utf-8")))
    sk_border_ways = load_sk_border_ways(border)
    ext_border_ways = fetch_overpass_border_ways(border)
    all_ways = ways + sk_border_ways + ext_border_ways
    print(f"Combined ways: {len(all_ways)} (CZ={len(ways)}, SK_buf={len(sk_border_ways)}, DE/AT/PL_buf={len(ext_border_ways)})", flush=True)

    # Progressive presets targeting crisp Czech + cross-border network <= 580 KB uncompressed
    presets = [
        (0.0055, 0.0038, 2_500.0),
        (0.0070, 0.0046, 3_000.0),
        (0.0085, 0.0055, 3_500.0),
        (0.0100, 0.0065, 4_000.0),
    ]
    chosen_text = ""
    chosen_obj = None
    for snap_deg, dp_eps, min_spur_m in presets:
        obj = build_graph_from_ways(
            all_ways,
            snap_deg=snap_deg,
            dp_eps=dp_eps,
            min_spur_m=min_spur_m,
            border=border,
            min_border_component_m=4_000.0,
        )
        text = json.dumps(obj, ensure_ascii=False, separators=(",", ":"))
        sz = len(text.encode("utf-8"))
        print(
            f"  preset snap={snap_deg} eps={dp_eps} spur={int(min_spur_m)}m: "
            f"nodes={len(obj['nodes'])//2}, edges={len(obj['edges'])}, size={sz:,} B",
            flush=True,
        )
        chosen_text = text
        chosen_obj = obj
        if sz <= 580_000:
            break

    assert chosen_obj is not None
    nodes = chosen_obj["nodes"]
    lats = [nodes[i] / 10_000.0 for i in range(0, len(nodes), 2)]
    lons = [nodes[i] / 10_000.0 for i in range(1, len(nodes), 2)]
    print(f"  rail bbox: lat [{min(lats):.4f}, {max(lats):.4f}], lon [{min(lons):.4f}, {max(lons):.4f}]", flush=True)

    out_path = ASSETS_DIR / "cz_rail_network.json"
    out_path.write_text(chosen_text, encoding="utf-8")
    print(f"Wrote {out_path.name}: {len(chosen_text.encode('utf-8')):,} B", flush=True)
    return out_path


def main() -> int:
    ASSETS_DIR.mkdir(parents=True, exist_ok=True)
    if "--rail-only" not in sys.argv:
        build_cz_regions()
        build_sk_outline()
    build_cz_rail_network()
    return 0


if __name__ == "__main__":
    sys.exit(main())
