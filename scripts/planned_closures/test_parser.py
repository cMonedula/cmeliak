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
        barca = by_ep[("Barca", "Košice")]
        self.assertEqual(barca["severity"], "INFO")
        self.assertFalse(barca["minorTrackWork"])
        self.assertIn("Opatrenia v osobnej doprave", barca["text"])
        self.assertIn("Komplexná rekonštrukcia výhybiek", barca["text"])
        self.assertNotIn("TSS GRADE", barca["text"])
        self.assertNotIn("opatr.v OsD", barca["text"])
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

    def test_discover_weekly_pdfs_decodes_percent_encoded_hrefs_with_empty_labels(self) -> None:
        html = """
        <a href="/sluzby-verejnosti/pre-cestujucich/plan-vyluk/_/attachment/inline/a1:b1/povolen%C3%A9%2050.pdf"></a>
        <a href="/sluzby-verejnosti/pre-cestujucich/plan-vyluk/_/attachment/inline/a2:b2/povolen%C3%A9_51.pdf"></a>
        <a href="/sluzby-verejnosti/pre-cestujucich/plan-vyluk/_/attachment/inline/a3:b3/schv%C3%A1len%C3%A9%2012_2026%20%C5%BEsr.pdf"></a>
        <a href="/sluzby-verejnosti/pre-cestujucich/plan-vyluk/_/attachment/inline/a4:b4/rocny_plan_vyluk_2027_O450_2_akt.pdf"></a>
        <a href="/sluzby-verejnosti/pre-cestujucich/plan-vyluk/_/attachment/inline/a5:b5/2_rocny_plan_vyluk_2027_2028_O450_2_akt.pdf"></a>
        """
        urls = fpc.discover_zsr_weekly_pdf_urls(html)
        self.assertEqual(len(urls), 2)
        self.assertEqual(urls[0][1], "povolené 50.pdf")
        self.assertEqual(urls[1][1], "povolené_51.pdf")
        self.assertTrue(urls[0][0].endswith("povolen%C3%A9%2050.pdf"))
        self.assertTrue(urls[1][0].endswith("povolen%C3%A9_51.pdf"))

    def test_zssk_exclusions_table_parser_extracts_rows_and_ignores_nav(self) -> None:
        from datetime import date, timedelta

        start_d = date(2026, 12, 13)
        long_dates = ",".join((start_d + timedelta(days=i)).strftime("%d.%m.%Y") for i in range(364))
        end_d_str = (start_d + timedelta(days=363)).strftime("%d.%m.%Y")
        html = f"""
        <header>
          <nav class="card">
            <a href="https://www.zssk.sk/vyluky/">Cesta vlakom Výluky Kariéra Prihlásenie</a>
          </nav>
        </header>
        <div class="vyluky-wrapper">
          <table class="table" id="exclusionsTable">
            <tbody>
              <tr onclick="showHideRow('hidden_row0', 'main_row0');" class="main_row main_row0"
                  data-search-terms-stanice="Kúty,Skalica na Slovensku"
                  data-search-terms-vlaky="Os 2401,Os 2402"
                  data-search-terms-datum="{long_dates}">
                <td>13.12.2026 00:00<br><span class="for-mobile-show">{end_d_str} 23:59</span></td>
                <td>{end_d_str} 23:59</td>
                <td><strong>Kúty<br><span class="for-mobile-show">Skalica na Slovensku</span></strong></td>
                <td><strong>Skalica na Slovensku</strong></td>
                <td>Os 2401, Os 2402</td>
                <td><img src="/dizajn/fassets/img/icons/nad.svg" alt="Náhradná autobusová doprava"></td>
                <td></td>
              </tr>
              <tr id="hidden_row0" class="hidden_row">
                <td colspan="7">
                  <strong>Náhradná autobusová doprava (NAD): Áno</strong>
                  <div class="info_na_web_wrapper">
                    <strong>Dôležité informácie:</strong>
                    <p>NÁHRADNÁ AUTOBUSOVÁ DOPRAVA KÚTY – SKALICA NA SLOVENSKU 13.12.2026 – 11.12.2027 Z prevádzkových dôvodov bude na trati Kúty – Skalica na Slovensku zavedená náhradná autobusová doprava (NAD). Vlaky, ktoré budú nahradené NAD :</p>
                    <table><tr><td>Kúty</td><td>pred železničnou stanicou</td></tr></table>
                  </div>
                  <div id="userForm">
                    <p><small>V NAD nie je možné zabezpečiť prepravu bicyklov.</small></p>
                  </div>
                </td>
              </tr>
              <tr onclick="showHideRow('hidden_row1', 'main_row1');" class="main_row main_row1"
                  data-search-terms-stanice="Košice,Spišské Vlachy"
                  data-search-terms-vlaky="Os 7800,Os 7804"
                  data-search-terms-datum="21.12.2026">
                <td>21.12.2026 00:00<br><span class="for-mobile-show">21.12.2026 15:30</span></td>
                <td>21.12.2026 15:30</td>
                <td><strong>Košice<br><span class="for-mobile-show">Spišské Vlachy</span></strong></td>
                <td><strong>Spišské Vlachy</strong></td>
                <td>Os 7800, Os 7804</td>
                <td></td>
                <td></td>
              </tr>
              <tr id="hidden_row1" class="hidden_row">
                <td colspan="7">
                  <strong>Náhradná autobusová doprava (NAD): Nie</strong>
                  <div class="info_na_web_wrapper">
                    <strong>Dôležité informácie:</strong>
                    <p>Zmena organizácie osobnej dopravy. V dôsledku prác dochádza k odriekaniu vlakov Os 78xx.</p>
                  </div>
                </td>
              </tr>
              <tr onclick="showHideRow('hidden_row2', 'main_row2');" class="main_row main_row2"
                  data-search-terms-stanice="Nové Zámky,Palárikovo"
                  data-search-terms-vlaky="Os 4712,Os 4716"
                  data-search-terms-datum="20.12.2026">
                <td>20.12.2026 08:00<br><span class="for-mobile-show">20.12.2026 12:00</span></td>
                <td>20.12.2026 12:00</td>
                <td><strong>Nové Zámky<br><span class="for-mobile-show">Palárikovo</span></strong></td>
                <td><strong>Palárikovo</strong></td>
                <td>Os 4712, Os 4716</td>
                <td></td>
                <td></td>
              </tr>
              <tr id="hidden_row2" class="hidden_row">
                <td colspan="7">
                  <strong>Náhradná autobusová doprava (NAD): Nie</strong>
                  <div class="info_na_web_wrapper">
                    <strong>Dôležité informácie:</strong>
                    <p>NÁSTUP A VÝSTUP NA OPAČNEJ STRANE Nové zámky - palárikovo 20.12.2026 Pre spoľahlivejšiu a bezpečnejšiu železničnú dopravu bude na trati Nové Zámky – Palárikovo prebiehať úprava infraštruktúry. V dôsledku výlukových prác sa bude na železničných zastávkach: · Ľudovítov · Sučany v čase od 08:00 hod. do 12:00 hod. vystupovať na opačnej strane. Za zníženie komfortu pri cestovaní, meškanie a prípadné komplikácie sa ospravedlňujeme.</p>
                  </div>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        """
        # 2026-12-13 18:00 CET
        gen_ms = 1797181200000
        items = fpc.parse_zssk_closures_html(html, generated_epoch_ms=gen_ms)
        self.assertEqual(len(items), 3)

        # Verify nav menu is nowhere in items
        joined = " ".join(x["text"] for x in items)
        self.assertNotIn("Cesta vlakom", joined)
        self.assertNotIn("Prihlásenie", joined)

        nad_item, cancel_item, info_item = items
        self.assertEqual(nad_item["severity"], "NAD")
        self.assertFalse(nad_item["minorTrackWork"])
        self.assertEqual(nad_item["endpoints"], ["Kúty", "Skalica na Slovensku"])
        self.assertEqual(nad_item["trains"], ["OS 2401", "OS 2402"])
        self.assertEqual(len(nad_item["windows"]), 60)
        self.assertIsNotNone(nad_item["validFromMs"])
        self.assertIsNotNone(nad_item["validUntilMs"])
        self.assertGreater(nad_item["validUntilMs"] - nad_item["validFromMs"], 300 * 86_400_000)
        self.assertNotIn("prepravu bicyklov", nad_item["text"])
        self.assertNotIn("pred železničnou stanicou", nad_item["text"])
        self.assertNotIn("Vlaky, ktoré budú nahradené NAD", nad_item["text"])
        self.assertFalse(nad_item["text"].startswith("Plánovaná výluka"))

        self.assertEqual(cancel_item["severity"], "CANCELLED")
        self.assertFalse(cancel_item["minorTrackWork"])
        self.assertEqual(cancel_item["windows"], [{"date": "2026-12-21", "startMin": 0, "endMin": 930}])

        self.assertEqual(info_item["severity"], "INFO")
        self.assertFalse(info_item["minorTrackWork"])
        self.assertEqual(info_item["windows"], [{"date": "2026-12-20", "startMin": 480, "endMin": 720}])
        self.assertNotIn("Pre spoľahlivejšiu a bezpečnejšiu", info_item["text"])
        self.assertNotIn("ospravedlňujeme", info_item["text"])
        self.assertIn("Ľudovítov, Sučany", info_item["text"])
        self.assertIn("08:00 do 12:00", info_item["text"])

    def test_extract_endpoints_handles_inline_switch_number_and_chaining(self) -> None:
        self.assertEqual(
            fpc.extract_endpoints("Výh. Slivník výh. č. 8 (TV Slivník od ÚO 422) - Slanec 2+TV"),
            ["Výh. Slivník", "Slanec"],
        )
        rows = [
            fpc.RawZsrRow(
                akcia="10016",
                etapa="10016",
                location="Kuzmice - Výh. Slivník výh. č. 8 2+TV (TV Slivník po ÚO 422)",
                purpose="Údržba koľaje",
                start_time="08:35",
                end_time="13:35",
                duration_min="300",
                dates=["2026-12-16"],
                until_date="",
                note="",
                nad="N",
            ),
            fpc.RawZsrRow(
                akcia="10016",
                etapa="10018",
                location="Výh. Slivník výh. č. 8 (TV Slivník od ÚO 422) - Slanec 2+TV",
                purpose="Údržba koľaje",
                start_time="08:35",
                end_time="13:35",
                duration_min="300",
                dates=["2026-12-16"],
                until_date="",
                note="",
                nad="N",
            ),
        ]
        items = fpc.process_zsr_rows(rows, generated_epoch_ms=1797181200000)
        self.assertEqual(len(items), 1)
        self.assertEqual(items[0]["endpoints"], ["Kuzmice", "Slanec"])

    def test_detect_column_map_handles_real_zsr_header_with_combined_time_and_dan(self) -> None:
        table = [
            [None] * 15 + ["ŽELEZNICE SLOVENSKEJ REPUBLIKY", "", ""],
            [None] * 18,
            ["", "POVOLENÉ VÝLUKY 51. týždeň 14.12.2026 - 20.12.2026"] + [""] * 16,
            [
                "",
                "P.č.",
                "Akcia",
                "Etapa",
                "Miesto konania",
                "Obj.",
                "Účel",
                "Plánovaný čas",
                "Po",
                "Ut",
                "St",
                "Št",
                "Pi",
                "So",
                "Ne",
                "Do",
                "Poznámka",
                "D\nA\nN",
            ],
            ["", "", "", "", "", "", "", "od do Min.", "14", "15", "16", "17", "18", "19", "20", "", "", ""],
        ]
        col_map, header_row_idx = fpc._detect_column_map(table)
        self.assertEqual(header_row_idx, 3)
        self.assertEqual(col_map["akcia"], 2)
        self.assertEqual(col_map["etapa"], 3)
        self.assertEqual(col_map["location"], 4)
        self.assertEqual(col_map["purpose"], 6)
        self.assertEqual(col_map["time_combined"], 7)
        self.assertEqual(col_map["day_cols"], [8, 9, 10, 11, 12, 13, 14])
        self.assertEqual(col_map["until"], 15)
        self.assertEqual(col_map["note"], 16)
        self.assertEqual(col_map["nad"], 17)

    def test_deduplicate_zsr_against_zssk_drops_overlapping_equal_or_lower_severity(self) -> None:
        zssk = [
            {
                "id": "zssk_vyluky:barca-kosice:2026-11-15:0:info",
                "carrier": "ZSSK Výluky",
                "severity": "INFO",
                "endpoints": ["Barca", "Košice"],
                "validFromMs": 1794697200000,
                "validUntilMs": 1797807540000,
            }
        ]
        zsr = [
            {
                "id": "zsr:265:barca-kosice:2026-12-07:0",
                "carrier": "ŽSR Plán výluk",
                "severity": "INFO",
                "endpoints": ["Barca", "Košice"],
                "validFromMs": 1796598000000,
                "validUntilMs": 1797202800000,
            },
            {
                "id": "zsr:1048:sabinov-velky-saris:2026-12-08:465",
                "carrier": "ŽSR Plán výluk",
                "severity": "NAD",
                "endpoints": ["Sabinov", "Veľký Šariš"],
                "validFromMs": 1796712300000,
                "validUntilMs": 1796731800000,
            },
        ]
        kept = fpc.deduplicate_zsr_against_zssk(zssk, zsr)
        self.assertEqual([x["id"] for x in kept], ["zsr:1048:sabinov-velky-saris:2026-12-08:465"])


if __name__ == "__main__":
    unittest.main()
