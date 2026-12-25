#!/usr/bin/env python3
"""Unit tests for the Správa železnic CIS JŘ -> rail-only GTFS converter."""

from __future__ import annotations

import csv
import datetime as dt
import gzip
import io
import json
from pathlib import Path
import sys
import tempfile
import unittest
import zipfile

SCRIPT_DIR = Path(__file__).resolve().parent
if str(SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPT_DIR))

import build_cz_rail_gtfs as conv  # noqa: E402


def _make_pa_xml(
    core: str = "--KADR000001",
    creation: str = "2026-12-01T10:00:00",
    ru: str = "1154",
    ctt: str = "50",
    traffic_type: str = "C1",
    train_type: str = "1",
    otn: str = "220",
    train_name: str = "Valašský expres",
    start_date: str = "2026-12-13",
    end_date: str = "2026-12-16",
    bitmap: str = "1111",
    locs: list[tuple[str, str, str, list[str], list[tuple[str, str, int]]]] | None = None,
) -> bytes:
    if locs is None:
        locs = [
            ("CZ", "33519", "Púchov - pass", ["0002"], [("ALA", "07:00:00", 0), ("ALD", "07:00:00", 0)]),
            ("CZ", "33520", "Horní Lideč", ["0001"], [("ALD", "07:10:00", 0)]),
            ("CZ", "33521", "Vl. průchod", ["0033"], [("ALA", "07:25:00", 0), ("ALD", "07:25:00", 0)]),
            ("CZ", "58378", "Pardubice hl. n.", ["0001"], [("ALA", "09:50:00", 0), ("ALD", "09:52:00", 0)]),
            ("CZ", "54500", "Praha hl. n.", ["0001"], [("ALA", "10:48:00", 0)]),
        ]

    loc_xml = []
    for cc, lpc, nm, acts, timings in locs:
        acts_xml = "".join(f"<TrainActivity><TrainActivityType>{a}</TrainActivityType></TrainActivity>" for a in acts)
        tim_xml = "".join(
            f'<Timing TimingQualifierCode="{q}"><Time>{t}.0000000+01:00</Time><Offset>{off}</Offset></Timing>'
            for q, t, off in timings
        )
        loc_xml.append(
            f"""
            <CZPTTLocation>
              <Location>
                <CountryCodeISO>{cc}</CountryCodeISO>
                <LocationPrimaryCode>{lpc}</LocationPrimaryCode>
                <PrimaryLocationName>{nm}</PrimaryLocationName>
              </Location>
              <TimingAtLocation>{tim_xml}</TimingAtLocation>
              <ResponsibleRU>{ru}</ResponsibleRU>
              <TrainType>{train_type}</TrainType>
              <TrafficType>{traffic_type}</TrafficType>
              <CommercialTrafficType>{ctt}</CommercialTrafficType>
              {acts_xml}
              <OperationalTrainNumber>{otn}</OperationalTrainNumber>
            </CZPTTLocation>
            """
        )

    nsp_xml = (
        f"<NetworkSpecificParameter><Name>CZTrainName</Name><Value>{train_name}</Value></NetworkSpecificParameter>"
        if train_name
        else ""
    )

    return f"""<?xml version="1.0" encoding="utf-8"?>
<CZPTTCISMessage>
  <Identifiers>
    <PlannedTransportIdentifiers>
      <ObjectType>PA</ObjectType>
      <Company>0054</Company>
      <Core>{core}</Core>
      <Variant>00</Variant>
      <TimetableYear>2027</TimetableYear>
    </PlannedTransportIdentifiers>
  </Identifiers>
  <CZPTTCreation>{creation}</CZPTTCreation>
  {nsp_xml}
  <CZPTTInformation>
    {"".join(loc_xml)}
    <PlannedCalendar>
      <BitmapDays>{bitmap}</BitmapDays>
      <ValidityPeriod>
        <StartDateTime>{start_date}T00:00:00</StartDateTime>
        <EndDateTime>{end_date}T00:00:00</EndDateTime>
      </ValidityPeriod>
    </PlannedCalendar>
  </CZPTTInformation>
</CZPTTCISMessage>
""".encode("utf-8")


def _make_cancel_xml(
    core: str = "--KADR000001",
    cancel_ts: str = "2026-12-10T08:00:00",
    start_date: str = "2026-12-14",
    end_date: str = "2026-12-15",
    bitmap: str = "11",
) -> bytes:
    return f"""<?xml version="1.0" encoding="utf-8"?>
<CZCanceledPTTMessage>
  <PlannedTransportIdentifiers>
    <ObjectType>PA</ObjectType>
    <Company>0054</Company>
    <Core>{core}</Core>
    <Variant>00</Variant>
    <TimetableYear>2027</TimetableYear>
  </PlannedTransportIdentifiers>
  <CZPTTCancelation>{cancel_ts}</CZPTTCancelation>
  <PlannedCalendar>
    <BitmapDays>{bitmap}</BitmapDays>
    <ValidityPeriod>
      <StartDateTime>{start_date}T00:00:00</StartDateTime>
      <EndDateTime>{end_date}T00:00:00</EndDateTime>
    </ValidityPeriod>
  </PlannedCalendar>
</CZCanceledPTTMessage>
""".encode("utf-8")


class CzechRailConverterTests(unittest.TestCase):

    def test_filters_non_passenger_stops_and_maps_commercial_category(self) -> None:
        xml_bytes = _make_pa_xml()
        kind, train, cancel = conv.parse_czptt_xml(xml_bytes)
        self.assertEqual(kind, "PA")
        self.assertIsNone(cancel)
        assert train is not None
        self.assertEqual(train.category, "EC")
        self.assertEqual(train.train_number, "220")
        self.assertEqual(train.train_name, "Valašský expres")
        # Operational stop 0002 and pass-through 0033 must be skipped
        self.assertEqual([s.name for s in train.stops], ["Horní Lideč", "Pardubice hl.n.", "Praha hl.n."])
        self.assertEqual([s.uic_id for s in train.stops], ["5433520", "5458378", "5454500"])

    def test_excludes_deadhead_c4_and_non_public_train_type(self) -> None:
        deadhead_xml = _make_pa_xml(ctt="", traffic_type="C4", otn="19999", train_name="")
        _, train_deadhead, _ = conv.parse_czptt_xml(deadhead_xml)
        self.assertIsNone(train_deadhead)

        private_xml = _make_pa_xml(ctt="84", traffic_type="11", train_type="0", otn="8888", train_name="")
        _, train_private, _ = conv.parse_czptt_xml(private_xml)
        self.assertIsNone(train_private)

    def test_maps_all_observed_commercial_categories(self) -> None:
        expected = {
            "50": "EC",
            "63": "IC",
            "69": "Ex",
            "70": "EN",
            "84": "Os",
            "94": "SC",
            "122": "Sp",
            "157": "R",
            "209": "rj",
            "9001": "TLX",
            "9002": "TL",
            "9003": "LE",
            "9004": "RJ",
            "9006": "NJ",
            "9010": "ES",
        }
        for code, cat in expected.items():
            _, train, _ = conv.parse_czptt_xml(_make_pa_xml(ctt=code, otn="501", train_name=""))
            assert train is not None, f"Expected valid train for CTT={code}"
            self.assertEqual(train.category, cat)

    def test_negative_timing_offset_shifts_times_and_dates(self) -> None:
        xml_bytes = _make_pa_xml(
            ctt="84",
            traffic_type="11",
            otn="5614",
            train_name="",
            start_date="2026-12-13",
            end_date="2026-12-13",
            bitmap="1",
            locs=[
                ("DE", "10500", "Bad Schandau", ["0001"], [("ALD", "23:50:30", -1)]),
                ("DE", "10501", "Schöna", ["0001"], [("ALA", "00:01:30", 0), ("ALD", "00:02:30", 0)]),
                ("CZ", "55659", "Děčín hl. n.", ["0001"], [("ALA", "00:19:00", 0)]),
            ],
        )
        _, train, _ = conv.parse_czptt_xml(xml_bytes)
        assert train is not None
        self.assertEqual(train.active_dates, {dt.date(2026, 12, 12)})
        self.assertEqual(conv.format_gtfs_seconds(train.stops[0].dep_sec), "23:50:30")
        self.assertEqual(conv.format_gtfs_seconds(train.stops[1].arr_sec), "24:01:30")
        self.assertEqual(conv.format_gtfs_seconds(train.stops[2].arr_sec), "24:19:00")

    def test_calendar_compression_round_trip(self) -> None:
        # Irregular weekday + exception mix over 4 weeks
        base = dt.date(2026, 12, 14)
        original = frozenset(
            base + dt.timedelta(days=d)
            for d in range(28)
            if (d % 7 in (0, 1, 2, 3, 4) and d != 11) or d == 20
        )
        bits, s_ymd, e_ymd, exceptions = conv.compress_calendar(original)

        s_d = dt.datetime.strptime(s_ymd, "%Y%m%d").date()
        e_d = dt.datetime.strptime(e_ymd, "%Y%m%d").date()
        added = {dt.datetime.strptime(d, "%Y%m%d").date() for d, t in exceptions if t == "1"}
        removed = {dt.datetime.strptime(d, "%Y%m%d").date() for d, t in exceptions if t == "2"}

        reconstructed = set()
        for i in range((e_d - s_d).days + 1):
            cur = s_d + dt.timedelta(days=i)
            if cur in removed:
                continue
            if cur in added or bits[cur.weekday()] == 1:
                reconstructed.add(cur)

        self.assertEqual(reconstructed, set(original))

    def test_gzip_decompression_and_incremental_cancel_semantics(self) -> None:
        base_xml = _make_pa_xml(core="--KADR999001", creation="2026-11-20T09:00:00", bitmap="1111")
        cancel_xml = _make_cancel_xml(core="--KADR999001", cancel_ts="2026-12-05T12:00:00", bitmap="11")
        gz_cancel = gzip.compress(cancel_xml)
        self.assertEqual(conv.decompress_xml_payload(gz_cancel), cancel_xml)

        with tempfile.TemporaryDirectory() as td:
            td_path = Path(td)
            local_zip = td_path / "JR2027.ZIP"
            with zipfile.ZipFile(local_zip, "w") as zf:
                zf.writestr("PA_0054_--KADR999001_00_2027.xml", base_xml)
                zf.writestr("cancel_PA_0054_--KADR999001_00_2027.xml", cancel_xml)

            records, _ = conv.collect_trains_from_sources(
                year=2027,
                local_zip=local_zip,
                include_monthly=False,
                cache_dir=None,
            )
            tr = records["0054|--KADR999001|00|2027"]
            # Dec 14 and Dec 15 canceled; Dec 13 and Dec 16 remain
            self.assertEqual(tr.active_dates, {dt.date(2026, 12, 13), dt.date(2026, 12, 16)})

            out_zip = td_path / "out.zip"
            coords_by_uic = {"5433520": (49.216, 18.097), "5458378": (50.0326, 15.7564), "5454500": (50.0839, 14.4359)}
            summary = conv.build_gtfs_zip(
                trains=list(records.values()),
                coords_by_uic=coords_by_uic,
                coords_by_name={},
                output_path=out_zip,
                feed_version="sz-2027-test",
            )
            self.assertEqual(summary["tripsCount"], 1)
            self.assertEqual(summary["stopsWithCoords"], 3)

            with zipfile.ZipFile(out_zip) as zf:
                routes = list(csv.DictReader(io.TextIOWrapper(zf.open("routes.txt"), "utf-8")))
                self.assertEqual(routes[0]["route_short_name"], "EC 220")
                self.assertEqual(routes[0]["route_long_name"], "Valašský expres")
                trips = list(csv.DictReader(io.TextIOWrapper(zf.open("trips.txt"), "utf-8")))
                self.assertEqual(trips[0]["trip_short_name"], "220")
                self.assertEqual(trips[0]["trip_headsign"], "Praha hl.n.")
                feed_info = list(csv.DictReader(io.TextIOWrapper(zf.open("feed_info.txt"), "utf-8")))
                self.assertEqual(feed_info[0]["feed_publisher_name"], "Správa železnic (CIS JŘ)")
                self.assertEqual(feed_info[0]["feed_start_date"], "20261213")
                self.assertEqual(feed_info[0]["feed_end_date"], "20261216")

    def test_maps_regiojet_ru_3246_correctly(self) -> None:
        rj_xml = _make_pa_xml(
            core="--KADR040964",
            ru="3246",
            ctt="9004",
            traffic_type="C1",
            otn="1045",
            train_name="RegioJet",
        )
        _, train, _ = conv.parse_czptt_xml(rj_xml)
        assert train is not None
        with tempfile.TemporaryDirectory() as td:
            out_zip = Path(td) / "rj.zip"
            conv.build_gtfs_zip(
                trains=[train],
                coords_by_uic={},
                coords_by_name={},
                output_path=out_zip,
                feed_version="sz-2027-rj-test",
            )
            with zipfile.ZipFile(out_zip) as zf:
                agencies = {
                    r["agency_id"]: r["agency_name"]
                    for r in csv.DictReader(io.TextIOWrapper(zf.open("agency.txt"), "utf-8"))
                }
                routes = list(csv.DictReader(io.TextIOWrapper(zf.open("routes.txt"), "utf-8")))
                self.assertEqual(agencies["3246"], "RegioJet a.s.")
                self.assertEqual(routes[0]["route_short_name"], "RJ 1045")

    def test_stop_coords_seed_homonyms_fixed(self) -> None:
        seed_path = SCRIPT_DIR / "stop_coords_seed.json"
        seed = json.loads(seed_path.read_text(encoding="utf-8"))
        expected_near = {
            ("broumov", "5453610"): (50.58070, 16.33952),
            ("adamov", "5433015"): (49.29533, 16.66348),
            ("kyjov", "5434675"): (49.01636, 17.12293),
            ("luzice", "5434825"): (48.82768, 17.06223),
            ("desna", "5454972"): (50.75349, 15.30890),
            ("tlumacov", "5436475"): (49.25404, 17.50132),
        }
        for (name, uic), (exp_lat, exp_lon) in expected_near.items():
            for source, key in (("by_name", name), ("by_uic", uic)):
                lat, lon = seed[source][key]
                self.assertAlmostEqual(lat, exp_lat, delta=0.05, msg=f"{source}[{key}] lat mismatch")
                self.assertAlmostEqual(lon, exp_lon, delta=0.05, msg=f"{source}[{key}] lon mismatch")
        # Broumov must not revert to okres Tachov (near Mariánské Lázně)
        self.assertGreater(seed["by_name"]["broumov"][1], 15.0)
        self.assertGreater(seed["by_uic"]["5453610"][1], 15.0)
        # Newly seeded OSM coordinates for Czech historic / seasonal stops
        for uic in (
            "5455376", "5455386", "5455396", "5455406", "5458020",
            "5478083", "5436496", "5434346", "5434316", "5436506",
        ):
            self.assertIn(uic, seed["by_uic"], f"Missing seeded UIC {uic}")
            lat, lon = seed["by_uic"][uic]
            self.assertGreater(lat, 48.5)
            self.assertGreater(lon, 13.5)

    def test_historic_cz_classification_and_kzc_s34_exclusion(self) -> None:
        def make_train(ru: str, name: str, stops: list[str]) -> conv.ParsedTrain:
            pts = [conv.StopPoint(f"540000{i}", nm, 36000 + i * 600, 36000 + i * 600) for i, nm in enumerate(stops)]
            return conv.ParsedTrain(
                pa_key=f"0054|test|{ru}",
                creation_ts="2026-12-01T10:00:00",
                ru_code=ru,
                category="Os",
                train_number="1234",
                train_name=name,
                stops=pts,
                active_dates={dt.date(2026, 12, 13)},
            )

        # Historic Czech operators -> True
        for ru in ("3207", "3265", "3407", "5258", "3366", "3644", "5135", "3825", "3807", "3924", "3642"):
            self.assertTrue(conv.is_historic_cz_train(make_train(ru, "", ["Tanvald", "Harrachov"])), f"RU {ru}")

        # KŽC nostalgic / excursion rides -> True
        self.assertTrue(conv.is_historic_cz_train(make_train("3332", "Pražský motoráček", ["Praha hl.n.", "Praha-Zličín"])))
        self.assertTrue(conv.is_historic_cz_train(make_train("3332", "Kokořínský rychlík", ["Praha-Čakovice", "Neratovice", "Mělník"])))

        # KŽC regular PID S34 -> False (stays in regular CZ GTFS)
        s34_full = make_train(
            "3332",
            "",
            ["Praha Masarykovo nádraží", "Praha-Vysočany", "Praha-Satalice", "Praha-Kbely", "Praha-Čakovice"],
        )
        s34_short = make_train("3332", "", ["Praha-Vysočany", "Praha-Čakovice"])
        s34_diverted = make_train("3332", "", ["Praha hl.n.", "Praha-Vysočany", "Praha-Rajská zahrada", "Praha-Satalice", "Praha-Kbely", "Praha-Čakovice"])
        s34_named = make_train("3332", "S34", ["Praha Masarykovo nádraží", "Praha-Čakovice"])
        self.assertTrue(conv.is_kzc_pid_s34(s34_full))
        self.assertFalse(conv.is_historic_cz_train(s34_full))
        self.assertTrue(conv.is_kzc_pid_s34(s34_short))
        self.assertFalse(conv.is_historic_cz_train(s34_short))
        self.assertTrue(conv.is_kzc_pid_s34(s34_diverted))
        self.assertFalse(conv.is_historic_cz_train(s34_diverted))
        self.assertTrue(conv.is_kzc_pid_s34(s34_named))
        self.assertFalse(conv.is_historic_cz_train(s34_named))

        # Regular commercial operators -> False
        for ru in ("1154", "3189", "3252", "3559", "3736", "3246", "3616", "3949"):
            self.assertFalse(conv.is_historic_cz_train(make_train(ru, "", ["Praha hl.n.", "Brno hl.n."])), f"RU {ru}")

    def test_main_splits_regular_and_historic_cz_gtfs(self) -> None:
        cd_xml = _make_pa_xml(core="--KADR100001", ru="1154", ctt="50", otn="220", train_name="Valašský expres")
        s34_xml = _make_pa_xml(
            core="--KADR100002",
            ru="3332",
            ctt="84",
            traffic_type="11",
            otn="12700",
            train_name="",
            locs=[
                ("CZ", "54001", "Praha Masarykovo nádraží", ["0001"], [("ALD", "08:00:00", 0)]),
                ("CZ", "54002", "Praha-Vysočany", ["0001"], [("ALA", "08:08:00", 0), ("ALD", "08:09:00", 0)]),
                ("CZ", "54003", "Praha-Čakovice", ["0001"], [("ALA", "08:22:00", 0)]),
            ],
        )
        kzc_hist_xml = _make_pa_xml(
            core="--KADR100003",
            ru="3332",
            ctt="84",
            traffic_type="11",
            otn="19701",
            train_name="Pražský motoráček",
            locs=[
                ("CZ", "54500", "Praha hl. n.", ["0001"], [("ALD", "09:00:00", 0)]),
                ("CZ", "54599", "Praha-Zličín", ["0001"], [("ALA", "09:30:00", 0)]),
            ],
        )
        zubacka_xml = _make_pa_xml(
            core="--KADR100004",
            ru="3207",
            ctt="84",
            traffic_type="11",
            otn="16201",
            train_name="Zubačka",
            locs=[
                ("CZ", "54701", "Tanvald", ["0001"], [("ALD", "10:00:00", 0)]),
                ("CZ", "54702", "Harrachov", ["0001"], [("ALA", "10:25:00", 0)]),
            ],
        )

        with tempfile.TemporaryDirectory() as td:
            td_path = Path(td)
            local_zip = td_path / "JR2027.ZIP"
            with zipfile.ZipFile(local_zip, "w") as zf:
                zf.writestr("PA_0054_--KADR100001_00_2027.xml", cd_xml)
                zf.writestr("PA_0054_--KADR100002_00_2027.xml", s34_xml)
                zf.writestr("PA_0054_--KADR100003_00_2027.xml", kzc_hist_xml)
                zf.writestr("PA_0054_--KADR100004_00_2027.xml", zubacka_xml)

            reg_zip = td_path / "cz_regular.zip"
            hist_zip = td_path / "cz_historic.zip"
            meta_json = td_path / "meta.json"
            rc = conv.main([
                "--local-zip", str(local_zip),
                "--year", "2027",
                "--exclude-historic",
                "--output", str(reg_zip),
                "--historic-output", str(hist_zip),
                "--meta-output", str(meta_json),
            ])
            self.assertEqual(rc, 0)

            with zipfile.ZipFile(reg_zip) as zf:
                reg_routes = [r["route_short_name"] for r in csv.DictReader(io.TextIOWrapper(zf.open("routes.txt"), "utf-8"))]
            with zipfile.ZipFile(hist_zip) as zf:
                hist_routes = [r["route_short_name"] for r in csv.DictReader(io.TextIOWrapper(zf.open("routes.txt"), "utf-8"))]

            self.assertEqual(sorted(reg_routes), ["EC 220", "Os 12700"])
            self.assertEqual(sorted(hist_routes), ["Os 16201", "Os 19701"])

            meta = json.loads(meta_json.read_text("utf-8"))
            self.assertEqual(meta["tripsCount"], 2)
            self.assertEqual(meta["historicTripsExtracted"], 2)
            self.assertEqual(meta["historic"]["tripsCount"], 2)


if __name__ == "__main__":
    unittest.main()
