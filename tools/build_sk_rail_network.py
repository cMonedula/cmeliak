#!/usr/bin/env python3
"""
Builds a compact offline Slovak & cross-border passenger railway graph from OpenStreetMap
(Overpass API) and validates coverage against app/src/main/assets/gtfs.zip.

Output schema (v1):
{
  "v": 1,
  "source": "OpenStreetMap contributors (ODbL)",
  "nodes": [latE4_0, lonE4_0, ...],
  "edges": [[u, v, lenMeters, bgFlag, [midLatE4_0, midLonE4_0, ...]], ...]
}
"""

import csv
import heapq
import io
import json
import math
import os
import time
import urllib.error
import urllib.parse
import urllib.request
import zipfile
from collections import defaultdict

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
GTFS_ZIP = os.path.join(ROOT, "app", "src", "main", "assets", "gtfs.zip")
OUT_JSON = os.path.join(ROOT, "app", "src", "main", "assets", "sk_rail_network.json")
CACHE_OSM = os.path.join(ROOT, "tools", ".osm_rail_cache.json")

OVERPASS_ENDPOINTS = [
    "https://overpass-api.de/api/interpreter",
    "https://overpass.kumi.systems/api/interpreter",
    "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
]

OVERPASS_QUERY = """
[out:json][timeout:120];
(
  way["railway"="rail"]["service"!~"."]["usage"!~"^(industrial|military|tourism)$"](47.68,16.80,49.65,22.62);
  way["railway"="narrow_gauge"]["service"!~"."](49.02,20.00,49.20,20.36);
  way["railway"="rail"]["usage"="main"]["service"!~"."](47.38,16.22,50.05,22.85);
  way["railway"="rail"]["usage"="branch"]["service"!~"."](47.65,16.48,49.82,22.75);
);
out body;
>;
out skel qt;
""".strip()

SK_CORE_BBOX = (47.68, 16.80, 49.65, 22.62)
TEZ_BBOX = (49.02, 20.00, 49.20, 20.36)


def haversine_m(lat1, lon1, lat2, lon2):
    r = 6371000.0
    p1 = math.radians(lat1)
    p2 = math.radians(lat2)
    dp = p2 - p1
    dl = math.radians(lon2 - lon1)
    a = math.sin(dp * 0.5) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl * 0.5) ** 2
    return 2.0 * r * math.atan2(math.sqrt(a), math.sqrt(max(0.0, 1.0 - a)))


def polyline_length_m(pts):
    total = 0.0
    for i in range(len(pts) - 1):
        total += haversine_m(pts[i][0], pts[i][1], pts[i + 1][0], pts[i + 1][1])
    return total


def point_to_segment_dist_m(px, py, ax, ay, bx, by):
    mid_lat = math.radians((ay + by) * 0.5 if abs(ay) <= 90 else (ax + bx) * 0.5)
    # args are (lat, lon)
    return _point_to_seg_latlon_m(px, py, ax, ay, bx, by)


def _point_to_seg_latlon_m(p_lat, p_lon, a_lat, a_lon, b_lat, b_lon):
    m_lat = 111132.0
    m_lon = 111320.0 * math.cos(math.radians((a_lat + b_lat) * 0.5))
    bx = (b_lon - a_lon) * m_lon
    by = (b_lat - a_lat) * m_lat
    px = (p_lon - a_lon) * m_lon
    py = (p_lat - a_lat) * m_lat
    len_sq = bx * bx + by * by
    if len_sq < 1e-6:
        return math.hypot(px, py)
    t = max(0.0, min(1.0, (px * bx + py * by) / len_sq))
    return math.hypot(px - t * bx, py - t * by)


def douglas_peucker_m(pts, tol_m):
    if len(pts) <= 2:
        return list(pts)
    max_d = -1.0
    idx = -1
    a = pts[0]
    b = pts[-1]
    for i in range(1, len(pts) - 1):
        d = _point_to_seg_latlon_m(pts[i][0], pts[i][1], a[0], a[1], b[0], b[1])
        if d > max_d:
            max_d = d
            idx = i
    if max_d > tol_m and idx != -1:
        left = douglas_peucker_m(pts[: idx + 1], tol_m)
        right = douglas_peucker_m(pts[idx:], tol_m)
        return left[:-1] + right
    return [a, b]


def in_bbox(lat, lon, bbox):
    return bbox[0] <= lat <= bbox[2] and bbox[1] <= lon <= bbox[3]


def fetch_osm_data():
    if os.path.exists(CACHE_OSM) and os.path.getsize(CACHE_OSM) > 100_000:
        print(f"Using cached OSM Overpass payload: {CACHE_OSM}")
        with open(CACHE_OSM, "r", encoding="utf-8") as f:
            return json.load(f)

    data = urllib.parse.urlencode({"data": OVERPASS_QUERY}).encode("utf-8")
    last_err = None
    for url in OVERPASS_ENDPOINTS:
        print(f"Querying Overpass API: {url} ...")
        req = urllib.request.Request(
            url,
            data=data,
            headers={
                "User-Agent": "CmeliakRailBuilder/1.0 (Android offline rail app)",
                "Content-Type": "application/x-www-form-urlencoded",
            },
        )
        try:
            with urllib.request.urlopen(req, timeout=150) as resp:
                raw = resp.read().decode("utf-8")
                parsed = json.loads(raw)
                elems = parsed.get("elements", [])
                if len(elems) < 1000:
                    raise RuntimeError(f"Too few elements returned ({len(elems)})")
                with open(CACHE_OSM, "w", encoding="utf-8") as f:
                    f.write(raw)
                print(f"Fetched {len(elems)} OSM elements from {url}")
                return parsed
        except Exception as e:
            print(f"Failed {url}: {e}")
            last_err = e
            time.sleep(2)
    raise RuntimeError(f"All Overpass endpoints failed: {last_err}")


def load_gtfs_stops_and_pairs():
    stops = {}
    pairs = set()
    with zipfile.ZipFile(GTFS_ZIP, "r") as z:
        with io.TextIOWrapper(z.open("stops.txt"), encoding="utf-8-sig") as f:
            for row in csv.DictReader(f):
                if row.get("stop_lat") and row.get("stop_lon"):
                    lat = float(row["stop_lat"])
                    lon = float(row["stop_lon"])
                    if lat != 0.0 and lon != 0.0:
                        stops[row["stop_id"]] = (row["stop_name"], lat, lon)
        with io.TextIOWrapper(z.open("stop_times.txt"), encoding="utf-8-sig") as f:
            prev = None
            for row in csv.DictReader(f):
                cur = (row["trip_id"], row["stop_id"])
                if prev and prev[0] == cur[0] and prev[1] != cur[1]:
                    a, b = prev[1], cur[1]
                    if a in stops and b in stops:
                        pairs.add((a, b) if a < b else (b, a))
                prev = cur
    return stops, pairs


def build_graph(osm_data, gtfs_stops):
    nodes = {}
    ways = []
    for el in osm_data["elements"]:
        t = el.get("type")
        if t == "node":
            nodes[el["id"]] = (el["lat"], el["lon"])
        elif t == "way":
            nds = el.get("nodes", [])
            tags = el.get("tags", {})
            if len(nds) >= 2:
                ways.append((nds, tags))

    print(f"Raw OSM: {len(nodes)} nodes, {len(ways)} ways")

    # Build initial multi-edge list: eid -> [u, v, pts[(lat, lon)], len_m, bg]
    # Initially each consecutive OSM node pair is an edge, later contracted.
    raw_edges = {}
    adj = defaultdict(set)
    next_eid = 0

    for nds, tags in ways:
        is_tez = tags.get("railway") == "narrow_gauge"
        for i in range(len(nds) - 1):
            u, v = nds[i], nds[i + 1]
            if u == v or u not in nodes or v not in nodes:
                continue
            lat1, lon1 = nodes[u]
            lat2, lon2 = nodes[v]
            mid_lat, mid_lon = (lat1 + lat2) * 0.5, (lon1 + lon2) * 0.5
            bg = 1 if (is_tez or in_bbox(mid_lat, mid_lon, SK_CORE_BBOX)) else 0
            d = haversine_m(lat1, lon1, lat2, lon2)
            raw_edges[next_eid] = [u, v, [(lat1, lon1), (lat2, lon2)], d, bg]
            adj[u].add(next_eid)
            adj[v].add(next_eid)
            next_eid += 1

    # Stitch tiny topological gaps <= 25m between degree-1 endpoints and nearby rail nodes
    grid = defaultdict(list)
    for nid in list(adj.keys()):
        if not adj[nid]:
            continue
        lat, lon = nodes[nid]
        grid[(int(lat * 100), int(lon * 100))].append(nid)

    stitched = 0
    for u in list(adj.keys()):
        if len(adj[u]) != 1:
            continue
        ulat, ulon = nodes[u]
        gx, gy = int(ulat * 100), int(ulon * 100)
        # Skip immediate neighbor of u
        existing_nbrs = set()
        for eid in adj[u]:
            eu, ev = raw_edges[eid][0], raw_edges[eid][1]
            existing_nbrs.add(ev if eu == u else eu)
        best_v = None
        best_d = 25.0
        for dx in (-1, 0, 1):
            for dy in (-1, 0, 1):
                for v in grid.get((gx + dx, gy + dy), ()):
                    if v == u or v in existing_nbrs or not adj[v]:
                        continue
                    vlat, vlon = nodes[v]
                    d = haversine_m(ulat, ulon, vlat, vlon)
                    if d < best_d:
                        best_d = d
                        best_v = v
        if best_v is not None:
            vlat, vlon = nodes[best_v]
            bg = 1 if in_bbox((ulat + vlat) * 0.5, (ulon + vlon) * 0.5, SK_CORE_BBOX) else 0
            raw_edges[next_eid] = [u, best_v, [(ulat, ulon), (vlat, vlon)], best_d, bg]
            adj[u].add(next_eid)
            adj[best_v].add(next_eid)
            next_eid += 1
            stitched += 1
    print(f"Stitched tiny endpoint gaps (<=25m): {stitched}")

    # Spatial index for GTFS stops to protect spur stations
    stop_grid = defaultdict(list)
    for _, (_, slat, slon) in gtfs_stops.items():
        stop_grid[(int(slat * 20), int(slon * 20))].append((slat, slon))

    def near_gtfs_stop(lat, lon, max_m=500.0):
        gx, gy = int(lat * 20), int(lon * 20)
        for dx in (-1, 0, 1):
            for dy in (-1, 0, 1):
                for slat, slon in stop_grid.get((gx + dx, gy + dy), ()):
                    if haversine_m(lat, lon, slat, slon) <= max_m:
                        return True
        return False

    def contract_deg2(protect_branch_ends=True):
        contracted = 0
        for n in list(adj.keys()):
            eids = adj.get(n)
            if not eids or len(eids) != 2:
                continue
            e1, e2 = tuple(eids)
            if e1 == e2:
                continue
            edge1 = raw_edges[e1]
            edge2 = raw_edges[e2]
            # Don't contract across different bg flags
            if edge1[4] != edge2[4]:
                continue
            u1, v1, pts1, len1, bg = edge1
            u2, v2, pts2, len2, _ = edge2
            a = u1 if v1 == n else v1
            b = u2 if v2 == n else v2
            if a == b:
                # avoid creating a self-loop
                continue
            # Orient pts1 as a -> n, pts2 as n -> b
            p1 = pts1 if v1 == n else list(reversed(pts1))
            p2 = pts2 if u2 == n else list(reversed(pts2))
            merged_pts = p1[:-1] + p2
            raw_edges[e1] = [a, b, merged_pts, len1 + len2, bg]
            adj[a].discard(e1)
            adj[a].add(e1)
            adj[b].discard(e2)
            adj[b].add(e1)
            adj[n].clear()
            del raw_edges[e2]
            contracted += 1
        return contracted

    print(f"Contracted degree-2 chains (pass 1): {contract_deg2()}")

    # Prune dead-end spurs < 1200 m unless near a GTFS stop
    pruned = 0
    changed = True
    while changed:
        changed = False
        for n in list(adj.keys()):
            eids = adj.get(n)
            if not eids or len(eids) != 1:
                continue
            eid = next(iter(eids))
            u, v, pts, length_m, bg = raw_edges[eid]
            if length_m < 1200.0:
                nlat, nlon = nodes[n]
                if not near_gtfs_stop(nlat, nlon, 500.0):
                    other = v if u == n else u
                    adj[n].clear()
                    adj[other].discard(eid)
                    del raw_edges[eid]
                    pruned += 1
                    changed = True
    print(f"Pruned short dead-end spurs (<1.2km without GTFS stop): {pruned}")

    print(f"Contracted degree-2 chains (pass 2): {contract_deg2()}")

    # Deduplicate parallel double tracks connecting same endpoints (u, v)
    pair_map = defaultdict(list)
    for eid, edge in list(raw_edges.items()):
        u, v = edge[0], edge[1]
        key = (u, v) if u < v else (v, u)
        pair_map[key].append(eid)

    deduped = 0
    for key, eids in pair_map.items():
        if len(eids) <= 1:
            continue
        # Sort longest or highest bg first, keep representative tracks if significantly different path
        kept = []
        for eid in sorted(eids, key=lambda i: (-raw_edges[i][4], raw_edges[i][3])):
            e = raw_edges[eid]
            pts = e[2]
            mid = pts[len(pts) // 2]
            duplicate = False
            for keid in kept:
                ke = raw_edges[keid]
                len_ratio = abs(e[3] - ke[3]) / max(ke[3], 1.0)
                kmid = ke[2][len(ke[2]) // 2]
                if len_ratio < 0.08 and haversine_m(mid[0], mid[1], kmid[0], kmid[1]) < 250.0:
                    duplicate = True
                    break
            if duplicate:
                u, v = e[0], e[1]
                adj[u].discard(eid)
                adj[v].discard(eid)
                del raw_edges[eid]
                deduped += 1
            else:
                kept.append(eid)
    print(f"Deduplicated parallel double tracks: {deduped}")
    print(f"Contracted degree-2 chains (pass 3): {contract_deg2()}")

    # Keep only largest / GTFS-relevant connected components (drop tiny isolated yard fragments < 3km)
    visited = set()
    comps = []
    for n in adj:
        if not adj[n] or n in visited:
            continue
        stack = [n]
        comp_nodes = set()
        comp_edges = set()
        while stack:
            cur = stack.pop()
            if cur in visited:
                continue
            visited.add(cur)
            comp_nodes.add(cur)
            for eid in adj[cur]:
                comp_edges.add(eid)
                eu, ev = raw_edges[eid][0], raw_edges[eid][1]
                nxt = ev if eu == cur else eu
                if nxt not in visited:
                    stack.append(nxt)
        total_len = sum(raw_edges[eid][3] for eid in comp_edges)
        has_stop = any(near_gtfs_stop(nodes[cn][0], nodes[cn][1], 1200.0) for cn in comp_nodes)
        comps.append((total_len, has_stop, comp_nodes, comp_edges))

    dropped_islands = 0
    for total_len, has_stop, comp_nodes, comp_edges in comps:
        if total_len < 3000.0 and not has_stop:
            for eid in comp_edges:
                raw_edges.pop(eid, None)
            for cn in comp_nodes:
                adj[cn].clear()
            dropped_islands += 1
    print(f"Dropped tiny isolated fragments: {dropped_islands}")

    # Re-index surviving nodes and serialize with adaptive Douglas-Peucker tolerance
    used_nodes = sorted({n for e in raw_edges.values() for n in (e[0], e[1])})
    node_idx = {nid: idx for idx, nid in enumerate(used_nodes)}

    for tol_m in (55.0, 75.0, 95.0):
        flat_nodes = []
        for nid in used_nodes:
            lat, lon = nodes[nid]
            flat_nodes.append(int(round(lat * 10000)))
            flat_nodes.append(int(round(lon * 10000)))

        serialized_edges = []
        for eid in sorted(raw_edges.keys()):
            u, v, pts, length_m, bg = raw_edges[eid]
            simp = douglas_peucker_m(pts, tol_m)
            # Keep endpoints exact as node indices; intermediate points are simp[1:-1]
            mids = []
            for p in simp[1:-1]:
                mids.append(int(round(p[0] * 10000)))
                mids.append(int(round(p[1] * 10000)))
            serialized_edges.append([node_idx[u], node_idx[v], int(round(length_m)), bg, mids])

        payload = {
            "v": 1,
            "source": "OpenStreetMap contributors (ODbL)",
            "nodes": flat_nodes,
            "edges": serialized_edges,
        }
        compact = json.dumps(payload, separators=(",", ":"))
        size_kb = len(compact.encode("utf-8")) / 1024.0
        print(f"Tolerance {tol_m:.0f}m -> {len(used_nodes)} nodes, {len(serialized_edges)} edges, {size_kb:.1f} KB")
        if size_kb <= 450.0 or tol_m == 95.0:
            return payload, compact

    raise AssertionError("Unreachable")


def validate_against_gtfs(payload, gtfs_stops, gtfs_pairs):
    flat_nodes = payload["nodes"]
    n_count = len(flat_nodes) // 2
    nlat = [flat_nodes[2 * i] / 10000.0 for i in range(n_count)]
    nlon = [flat_nodes[2 * i + 1] / 10000.0 for i in range(n_count)]

    edges = []
    adj = [[] for _ in range(n_count)]
    v_grid = defaultdict(list)

    for eidx, e in enumerate(payload["edges"]):
        u, v, length_m, bg, mids = e
        pts = [(nlat[u], nlon[u])]
        for i in range(0, len(mids), 2):
            pts.append((mids[i] / 10000.0, mids[i + 1] / 10000.0))
        pts.append((nlat[v], nlon[v]))

        cum = [0.0]
        for i in range(len(pts) - 1):
            cum.append(cum[-1] + haversine_m(pts[i][0], pts[i][1], pts[i + 1][0], pts[i + 1][1]))
        edges.append((u, v, pts, cum, cum[-1]))
        adj[u].append(eidx)
        adj[v].append(eidx)
        for vidx, (plat, plon) in enumerate(pts):
            v_grid[(int(math.floor(plat * 10)), int(math.floor(plon * 10)))].append((eidx, vidx, plat, plon))

    def snap_candidates(lat, lon, max_m=2500.0, k=4):
        gx = int(math.floor(lat * 10))
        gy = int(math.floor(lon * 10))
        best_by_edge = {}
        for dx in (-1, 0, 1):
            for dy in (-1, 0, 1):
                for eidx, vidx, plat, plon in v_grid.get((gx + dx, gy + dy), ()):
                    d = haversine_m(lat, lon, plat, plon)
                    if d <= max_m:
                        prev = best_by_edge.get(eidx)
                        if prev is None or d < prev[0]:
                            best_by_edge[eidx] = (d, eidx, vidx)
        return sorted(best_by_edge.values(), key=lambda x: x[0])[:k]

    def route_dist(a_lat, a_lon, b_lat, b_lon):
        direct = haversine_m(a_lat, a_lon, b_lat, b_lon)
        ca = snap_candidates(a_lat, a_lon)
        cb = snap_candidates(b_lat, b_lon)
        if not ca or not cb:
            return None
        best = None
        cb_map = {eidx: (d, vidx) for d, eidx, vidx in cb}
        for da, eidx, va in ca:
            if eidx in cb_map:
                db, vb = cb_map[eidx]
                cum = edges[eidx][3]
                seg_d = abs(cum[vb] - cum[va]) + da + db
                if best is None or seg_d < best:
                    best = seg_d

        goal = {}
        for db, eidx, vb in cb:
            u, v, _, cum, tot = edges[eidx]
            du = cum[vb] + db
            dv = (tot - cum[vb]) + db
            if u not in goal or du < goal[u]:
                goal[u] = du
            if v not in goal or dv < goal[v]:
                goal[v] = dv

        max_allowed = max(direct * 2.6, direct + 15000.0)
        pq = []
        dist_map = {}
        for da, eidx, va in ca:
            u, v, _, cum, tot = edges[eidx]
            du = cum[va] + da
            dv = (tot - cum[va]) + da
            for node, d0 in ((u, du), (v, dv)):
                if d0 < dist_map.get(node, 1e18):
                    dist_map[node] = d0
                    heapq.heappush(pq, (d0 + haversine_m(nlat[node], nlon[node], b_lat, b_lon), d0, node))

        while pq:
            f, g, cur = heapq.heappop(pq)
            if best is not None and f >= best:
                break
            if f > max_allowed:
                break
            if g > dist_map.get(cur, 1e18):
                continue
            if cur in goal:
                cand = g + goal[cur]
                if cand <= max_allowed and (best is None or cand < best):
                    best = cand
            for eidx in adj[cur]:
                u, v, _, _, tot = edges[eidx]
                nxt = v if u == cur else u
                ng = g + tot
                if ng < dist_map.get(nxt, 1e18) and ng <= max_allowed:
                    dist_map[nxt] = ng
                    heapq.heappush(pq, (ng + haversine_m(nlat[nxt], nlon[nxt], b_lat, b_lon), ng, nxt))
        return best

    sk_stops = [(sid, v) for sid, v in gtfs_stops.items() if in_bbox(v[1], v[2], SK_CORE_BBOX)]
    snapped_1km = sum(1 for _, (_, lat, lon) in sk_stops if any(c[0] <= 1000.0 for c in snap_candidates(lat, lon, 1000.0, 1)))
    snapped_25km = sum(1 for _, (_, lat, lon) in sk_stops if snap_candidates(lat, lon, 2500.0, 1))
    print(f"SK GTFS stops snapped <=1.0km: {snapped_1km}/{len(sk_stops)} ({100.0*snapped_1km/len(sk_stops):.1f}%), <=2.5km: {snapped_25km}/{len(sk_stops)} ({100.0*snapped_25km/len(sk_stops):.1f}%)")

    sk_pairs = [(a, b) for a, b in gtfs_pairs if in_bbox(gtfs_stops[a][1], gtfs_stops[a][2], SK_CORE_BBOX) and in_bbox(gtfs_stops[b][1], gtfs_stops[b][2], SK_CORE_BBOX)]
    routed_ok = 0
    for a, b in sk_pairs:
        _, la, loa = gtfs_stops[a]
        _, lb, lob = gtfs_stops[b]
        if route_dist(la, loa, lb, lob) is not None:
            routed_ok += 1
    print(f"SK adjacent GTFS stop pairs routed cleanly: {routed_ok}/{len(sk_pairs)} ({100.0*routed_ok/len(sk_pairs):.1f}%)")

    # Spot checks by substring
    def find_stop(sub):
        for sid, (name, lat, lon) in gtfs_stops.items():
            if sub.lower() in name.lower():
                return name, lat, lon
        return None

    checks = [
        ("Zvolen os.st.", "Banská Bystrica"),
        ("Žilina", "Ružomberok"),
        ("Bratislava hl.st.", "Trnava"),
        ("Poprad-Tatry", "Štrbské Pleso"),
        ("Bratislava hl.st.", "Wien Hbf"),
    ]
    for sa, sb in checks:
        pa = find_stop(sa)
        pb = find_stop(sb)
        if pa and pb:
            d_direct = haversine_m(pa[1], pa[2], pb[1], pb[2])
            d_rail = route_dist(pa[1], pa[2], pb[1], pb[2])
            print(f"Spot check {pa[0]} -> {pb[0]}: direct={d_direct/1000:.1f} km, rail={f'{d_rail/1000:.1f} km' if d_rail else 'FALLBACK'}")


def main():
    osm = fetch_osm_data()
    gtfs_stops, gtfs_pairs = load_gtfs_stops_and_pairs()
    payload, compact = build_graph(osm, gtfs_stops)
    with open(OUT_JSON, "w", encoding="utf-8") as f:
        f.write(compact)
    print(f"Wrote {OUT_JSON} ({os.path.getsize(OUT_JSON)} bytes)")
    validate_against_gtfs(payload, gtfs_stops, gtfs_pairs)


if __name__ == "__main__":
    main()
