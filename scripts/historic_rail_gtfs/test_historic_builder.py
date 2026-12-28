#!/usr/bin/env python3
"""Unit tests for the combined SK + CZ Historic Rail GTFS builder."""

from __future__ import annotations

import csv
import io
import json
from pathlib import Path
import sys
import tempfile
import unittest
import zipfile

SCRIPT_DIR = Path(__file__).resolve().parent
REPO_ROOT = SCRIPT_DIR.parents[1]
if str(SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPT_DIR))

import build_historic_gtfs as hbuild  # noqa: E402


class HistoricGtfsBuilderTests(unittest.TestCase):

    def test_real_sk_2026_catalog_loads_and_matches_uic_stops(self) -> None:
        sk_gtfs = REPO_ROOT / "app" / "src" / "main" / "assets" / "gtfs.zip"
        catalog_dir = REPO_ROOT / "historic_timetable"
        seed = REPO_ROOT / "scripts" / "czech_rail_gtfs" / "stop_coords_seed.json"

        with tempfile.TemporaryDirectory() as td:
            td_path = Path(td)
            out_zip = td_path / "historic_rail_gtfs.zip"
            events_json = td_path / "historic_events.json"
            meta_json = td_path / "meta.json"

            summary = hbuild.build_historic_gtfs(
                catalog_dir=catalog_dir,
                sk_gtfs_zip=sk_gtfs,
                coords_seed=seed,
                cz_historic_zip=None,
                output_path=out_zip,
                events_output=events_json,
                meta_output=meta_json,
            )

            self.assertGreaterEqual(summary["skCatalogEventsCount"], 86)
            self.assertEqual(summary["czHistoricTripsCount"], 0)
            ratio = summary["routeStopsMatchedUic"] / max(1, summary["routeStopsTotal"])
            self.assertGreaterEqual(ratio, 0.80, f"Low UIC match ratio: {summary['routeStopsMatchedUic']}/{summary['routeStopsTotal']}")

            events = json.loads(events_json.read_text("utf-8"))
            self.assertEqual(events["format"], "cmeliak-historic-events")
            self.assertEqual(len(events["events"]), summary["skCatalogEventsCount"])
            confirmed_events = sum(1 for e in events["events"] if e["status"] == "confirmed")
            planned_events = sum(1 for e in events["events"] if e["status"] == "planned")
            self.assertEqual(planned_events, summary["skPlannedEventsCount"])
            self.assertEqual(confirmed_events + planned_events, summary["skCatalogEventsCount"])
            ids = [e["id"] for e in events["events"]]
            self.assertEqual(len(ids), len(set(ids)), "Duplicate event IDs detected")

            with zipfile.ZipFile(out_zip) as zf:
                names = set(zf.namelist())
                for required in (
                    "agency.txt",
                    "stops.txt",
                    "routes.txt",
                    "trips.txt",
                    "stop_times.txt",
                    "calendar.txt",
                    "calendar_dates.txt",
                    "feed_info.txt",
                    "historic_events.json",
                ):
                    self.assertIn(required, names)
                agencies = {
                    row["agency_id"]: row
                    for row in csv.DictReader(io.TextIOWrapper(zf.open("agency.txt"), "utf-8-sig"))
                }
                self.assertIn("hist_sk:chz", agencies)
                self.assertEqual(agencies["hist_sk:chz"]["agency_name"], "Čiernohronská železnica")
                self.assertEqual(agencies["hist_sk:chz"]["agency_url"], "https://www.chz.sk")
            self.assertEqual(summary["stopsWithCoords"], summary["stopsCount"])

    def test_confirmed_sk_trip_and_cz_historic_merge_share_uic_stops(self) -> None:
        sk_gtfs = REPO_ROOT / "app" / "src" / "main" / "assets" / "gtfs.zip"
        with tempfile.TemporaryDirectory() as td:
            td_path = Path(td)
            cat_dir = td_path / "cat"
            cat_dir.mkdir()
            catalog = {
                "format": "cmeliak-historic-catalog",
                "schemaVersion": 1,
                "country": "SK",
                "year": 2026,
                "entries": [
                    {
                        "id": "sk-test-orava",
                        "title": "Test Orava",
                        "kind": "ride",
                        "status": "confirmed",
                        "carrierId": "historic",
                        "country": "SK",
                        "dates": ["2026-12-30"],
                        "route": ["Vrútky", "Kraľovany"],
                        "roundTrip": False,
                        "rollingStock": "750.182",
                        "traction": "diesel",
                        "trips": [
                            {
                                "trainCode": "MOs 30200",
                                "headsign": "Kraľovany",
                                "stops": [
                                    {"name": "Vrútky", "dep": "09:00"},
                                    {"name": "Kraľovany", "arr": "09:20"},
                                ],
                            }
                        ],
                    }
                ],
            }
            (cat_dir / "sk_test.json").write_text(json.dumps(catalog, ensure_ascii=False), encoding="utf-8")

            cz_hist_zip = td_path / "cz_hist.zip"
            with zipfile.ZipFile(cz_hist_zip, "w") as zf:
                zf.writestr("agency.txt", "agency_id,agency_name,agency_url,agency_timezone,agency_lang\n3332,KŽC Doprava,https://www.kzc.cz,Europe/Prague,cs\n")
                zf.writestr("stops.txt", "stop_id,stop_name,stop_desc,stop_lat,stop_lon\n5454500,Praha hl.n.,,50.0839,14.4359\n5459999,Praha-Zličín,,50.0560,14.2890\n")
                zf.writestr("routes.txt", "route_id,agency_id,route_short_name,route_long_name,route_type,route_color,route_text_color\nR_1,3332,Os 19701,Pražský motoráček,2,2E7D32,FFFFFF\n")
                zf.writestr("calendar.txt", "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date\nSV_1,0,0,0,0,0,1,1,20261213,20261227\n")
                zf.writestr("calendar_dates.txt", "service_id,date,exception_type\n")
                zf.writestr("trips.txt", "route_id,service_id,trip_id,trip_headsign,trip_short_name,wheelchair_accessible\nR_1,SV_1,T_1,Praha-Zličín,19701,0\n")
                zf.writestr("stop_times.txt", "trip_id,arrival_time,departure_time,stop_id,stop_sequence\nT_1,09:00:00,09:00:00,5454500,1\nT_1,09:30:00,09:30:00,5459999,2\n")

            out_zip = td_path / "combined.zip"
            summary = hbuild.build_historic_gtfs(
                catalog_dir=cat_dir,
                sk_gtfs_zip=sk_gtfs,
                coords_seed=None,
                cz_historic_zip=cz_hist_zip,
                output_path=out_zip,
            )
            self.assertEqual(summary["skConfirmedTripsCount"], 1)
            self.assertEqual(summary["czHistoricTripsCount"], 1)
            self.assertEqual(summary["totalTripsCount"], 2)

            with zipfile.ZipFile(out_zip) as zf:
                agencies = {r["agency_id"]: r["agency_name"] for r in csv.DictReader(io.TextIOWrapper(zf.open("agency.txt"), "utf-8"))}
                stops = {r["stop_id"]: r["stop_name"] for r in csv.DictReader(io.TextIOWrapper(zf.open("stops.txt"), "utf-8"))}
                trips = list(csv.DictReader(io.TextIOWrapper(zf.open("trips.txt"), "utf-8")))

                self.assertIn("hist_sk:historic", agencies)
                self.assertIn("hist_cz:3332", agencies)
                self.assertEqual(len(trips), 2)
                # SK stops reuse bare 56... UIC IDs and CZ stops reuse bare 54... UIC IDs
                self.assertTrue(any(sid.startswith("56") and nm == "Vrútky" for sid, nm in stops.items()))
                self.assertIn("5454500", stops)

    def test_catalog_index_entries_exist_and_are_valid(self) -> None:
        index_path = REPO_ROOT / "historic_timetable" / "index.json"
        index_data = json.loads(index_path.read_text("utf-8"))
        self.assertEqual(index_data.get("format"), "cmeliak-historic-catalog-index")
        catalogs = index_data.get("catalogs") or []
        ids = {c.get("id") for c in catalogs}
        self.assertIn("sk-2026", ids)
        self.assertIn("sk-2027", ids)

        for item in catalogs:
            cat_path = REPO_ROOT / str(item["path"])
            self.assertTrue(cat_path.is_file(), f"Missing catalog file: {cat_path}")
            data = json.loads(cat_path.read_text("utf-8"))
            self.assertEqual(data.get("format"), "cmeliak-historic-catalog")
            self.assertEqual(data.get("year"), item.get("year"))
            self.assertIsInstance(data.get("entries"), list)

    def test_fare_metadata_is_preserved_in_historic_events_json(self) -> None:
        sk_gtfs = REPO_ROOT / "app" / "src" / "main" / "assets" / "gtfs.zip"
        with tempfile.TemporaryDirectory() as td:
            td_path = Path(td)
            cat_dir = td_path / "cat"
            cat_dir.mkdir()
            catalog = {
                "format": "cmeliak-historic-catalog",
                "schemaVersion": 1,
                "country": "SK",
                "year": 2027,
                "entries": [
                    {
                        "id": "sk-test-fare",
                        "title": "Test Fare Train",
                        "kind": "ride",
                        "status": "planned",
                        "carrierId": "historic",
                        "country": "SK",
                        "dates": ["2027-01-06"],
                        "route": ["Trenčianska Teplá", "Trenčianske Teplice"],
                        "fare": {
                            "currency": "EUR",
                            "isFree": False,
                            "standardDiscountsApply": False,
                            "note": "Predaj lístkov priamo vo vlaku.",
                            "tiers": [
                                {"category": "adult", "label": "Dospelý", "price": 6.0, "roundTripPrice": 10.0},
                                {"category": "child", "label": "Dieťa 6–15 r.", "price": 3.0, "roundTripPrice": 5.0},
                                {"category": "invalid_cat", "label": "Špeciál", "price": "4,50"},
                            ],
                        },
                        "trips": [],
                    },
                    {
                        "id": "sk-test-no-fare",
                        "title": "Test No Fare",
                        "kind": "ride",
                        "status": "planned",
                        "carrierId": "historic",
                        "country": "SK",
                        "dates": ["2027-01-07"],
                        "route": ["Bratislava hl.st."],
                        "trips": [],
                    },
                ],
            }
            (cat_dir / "sk_fare.json").write_text(json.dumps(catalog, ensure_ascii=False), encoding="utf-8")

            out_zip = td_path / "fare.zip"
            hbuild.build_historic_gtfs(
                catalog_dir=cat_dir,
                sk_gtfs_zip=sk_gtfs,
                coords_seed=None,
                cz_historic_zip=None,
                output_path=out_zip,
            )

            with zipfile.ZipFile(out_zip) as zf:
                events_doc = json.loads(zf.read("historic_events.json").decode("utf-8"))
                by_id = {e["id"]: e for e in events_doc["events"]}
                with_fare = by_id["sk-test-fare"]
                self.assertIn("fare", with_fare)
                fare = with_fare["fare"]
                self.assertEqual(fare["currency"], "EUR")
                self.assertFalse(fare["isFree"])
                self.assertFalse(fare["standardDiscountsApply"])
                self.assertEqual(fare["note"], "Predaj lístkov priamo vo vlaku.")
                self.assertEqual(len(fare["tiers"]), 3)
                self.assertEqual(fare["tiers"][0]["price"], 6.0)
                self.assertEqual(fare["tiers"][0]["roundTripPrice"], 10.0)
                self.assertEqual(fare["tiers"][2]["category"], "custom")
                self.assertEqual(fare["tiers"][2]["price"], 4.5)
                self.assertNotIn("fare", by_id["sk-test-no-fare"])


if __name__ == "__main__":
    unittest.main()
