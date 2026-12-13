import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import fetch_planned_closures as fpc


class PlannedClosuresParserTest(unittest.TestCase):

    def test_extract_endpoints_expands_abbreviations_and_keeps_hyphenated_names(self) -> None:
        self.assertEqual(
            fpc.extract_endpoints("Sp.Vlachy - Markušovce 2, úsek k.od vch.náv."),
            ["Spišské Vlachy", "Markušovce"],
        )
        self.assertEqual(
            fpc.extract_endpoints("Poprad-Tatry - Výh. Gánovce 1 + TV, Poprad-Tatry, úsek koľaje"),
            ["Poprad-Tatry", "Výh. Gánovce"],
        )
        self.assertEqual(
            fpc.extract_endpoints("Bratislava hlavná stanica - Bratislava-Lamač 2 +TV"),
            ["Bratislava hlavná stanica", "Bratislava-Lamač"],
        )
        self.assertEqual(
            fpc.extract_endpoints("Dobrá Niva - Sása-Pliešovce"),
            ["Dobrá Niva", "Sása-Pliešovce"],
        )
        self.assertEqual(
            fpc.extract_endpoints("Zvolen OS - Hr.Dúbrava 2 + TV, Zvolen OS 2 v pokr.úsek"),
            ["Zvolen osobná stanica", "Hronská Dúbrava"],
        )

    def test_passing_loop_chaining_and_noise_filtering(self) -> None:
        rows = [
            fpc.RawZsrRow(
                akcia="1017",
                etapa="1017",
                location="Bánovce nad Ondavou - Výh. Hrinište z + TV",
                purpose="Údržba koľaje",
                start_time="10:15",
                end_time="15:30",
                duration_min="315",
                dates=["2026-12-09"],
                until_date="",
                note="",
                nad="A",
            ),
            fpc.RawZsrRow(
                akcia="1017",
                etapa="1018",
                location="Výh. Hrinište z - Trebišov + TV",
                purpose="Údržba koľaje",
                start_time="10:15",
                end_time="15:30",
                duration_min="315",
                dates=["2026-12-09"],
                until_date="",
                note="",
                nad="A",
            ),
            fpc.RawZsrRow(
                akcia="1005",
                etapa="1005",
                location="Výh. Slivník ŠRT - Výh. Slančík ŠRT + TV",
                purpose="Údržba koľaje",
                start_time="08:00",
                end_time="14:00",
                duration_min="360",
                dates=["2026-12-15", "2026-12-16"],
                until_date="",
                note="",
                nad="N",
            ),
            fpc.RawZsrRow(
                akcia="30112",
                etapa="odch.",
                location="Považská Bystrica - Púchov 2",
                purpose="Údržba koľaje",
                start_time="13:05",
                end_time="13:45",
                duration_min="40",
                dates=["2026-12-09"],
                until_date="",
                note="pravidelná pochôdzka v tuneli Milochov",
                nad="N",
            ),
            fpc.RawZsrRow(
                akcia="2T02",
                etapa="2T02",
                location="TNS Kozárovce, TE=bez obmedzenia",
                purpose="Rek. rozvodne 110kV",
                start_time="00:00",
                end_time="24:00",
                duration_min="1440",
                dates=["2026-12-14"],
                until_date="31.03.2027",
                note="",
                nad="N",
            ),
        ]

        items = fpc.process_zsr_rows(rows, generated_epoch_ms=1797160000000)
        self.assertEqual(len(items), 1)
        chained = items[0]
        self.assertEqual(chained["endpoints"], ["Bánovce nad Ondavou", "Trebišov"])
        self.assertEqual(chained["severity"], "NAD")
        self.assertFalse(chained["minorTrackWork"])
        self.assertEqual(chained["windows"], [{"date": "2026-12-09", "startMin": 615, "endMin": 930}])

    def test_severity_classification_for_passenger_measures_and_minor_track_work(self) -> None:
        rows = [
            fpc.RawZsrRow(
                akcia="265",
                etapa="B",
                location="Barca - Košice 2, Košice, úsek od 2L",
                purpose="KRV",
                start_time="00:00",
                end_time="24:00",
                duration_min="1440",
                dates=["2026-12-10"],
                until_date="20.12.2026",
                note="TSS GRADE, AŽD, Lived, opatr.v OsD",
                nad="N",
            ),
            fpc.RawZsrRow(
                akcia="10025",
                etapa="10025",
                location="Barca - Krásna nad Hornádom 1 +TV",
                purpose="Zaistenie pracoviska",
                start_time="00:00",
                end_time="04:00",
                duration_min="240",
                dates=["2026-12-15"],
                until_date="",
                note="NEPREJAZDNÉ",
                nad="N",
            ),
            fpc.RawZsrRow(
                akcia="10125",
                etapa="10125",
                location="Svit - Poprad-Tatry 1",
                purpose="Naváranie srdcovky",
                start_time="07:30",
                end_time="12:30",
                duration_min="300",
                dates=["2026-12-08"],
                until_date="",
                note="",
                nad="N",
            ),
        ]

        items = fpc.process_zsr_rows(rows, generated_epoch_ms=1797160000000)
        by_ep = {tuple(x["endpoints"]): x for x in items}
        self.assertEqual(by_ep[("Barca", "Košice")]["severity"], "NAD")
        self.assertFalse(by_ep[("Barca", "Košice")]["minorTrackWork"])
        self.assertEqual(by_ep[("Barca", "Krásna nad Hornádom")]["severity"], "CANCELLED")
        self.assertFalse(by_ep[("Barca", "Krásna nad Hornádom")]["minorTrackWork"])
        self.assertEqual(by_ep[("Svit", "Poprad-Tatry")]["severity"], "INFO")
        self.assertTrue(by_ep[("Svit", "Poprad-Tatry")]["minorTrackWork"])

    def test_zssk_html_parser_extracts_trains_endpoints_and_dates(self) -> None:
        html = """
        <main>
          <article class="card">
            <h3><a href="/vyluky/sabinov-velky-saris-nad/">Výluka Sabinov - Veľký Šariš</a></h3>
            <p>Dňa 08. 12. 2026 v čase 07:45 - 13:10 budú vlaky Os 8712 a REX 1940 v úseku Sabinov - Veľký Šariš nahradené NAD.</p>
          </article>
        </main>
        """
        items = fpc.parse_zssk_closures_html(html, generated_epoch_ms=1797160000000)
        self.assertEqual(len(items), 1)
        item = items[0]
        self.assertEqual(item["severity"], "NAD")
        self.assertFalse(item["minorTrackWork"])
        self.assertEqual(item["endpoints"], ["Sabinov", "Veľký Šariš"])
        self.assertEqual(item["trains"], ["OS 8712", "REX 1940"])
        self.assertEqual(item["windows"], [{"date": "2026-12-08", "startMin": 465, "endMin": 790}])
        self.assertTrue(item["link"].endswith("/vyluky/sabinov-velky-saris-nad/"))

    def test_discover_weekly_pdfs_ignores_monthly_and_yearly(self) -> None:
        html = """
        <a href="/files/plan-vyluk/rocny-plan-vyluk-2027.pdf">Ročný plán výluk 2027</a>
        <a href="/files/plan-vyluk/mesacny-december-2026.pdf">Plán výlukovej činnosti na mesiac december 2026</a>
        <a href="/files/plan-vyluk/povolene-vyluky-51-tyzden.pdf">Povolené výluky 51. týždeň 14.12.2026 - 20.12.2026</a>
        """
        urls = fpc.discover_zsr_weekly_pdf_urls(html)
        self.assertEqual(len(urls), 1)
        self.assertTrue(urls[0][0].endswith("povolene-vyluky-51-tyzden.pdf"))


if __name__ == "__main__":
    unittest.main()
