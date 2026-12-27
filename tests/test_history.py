import unittest

import pandas as pd

from pointage_history import history_html, history_table, osm_url


class HistoryTests(unittest.TestCase):
    def test_links_follow_rows_and_preserve_original(self):
        logs = pd.DataFrame({
            "Latitude": [48.25, -12.1], "Longitude": [-2.7, 0],
            "Action": ["Check-in", "one"], "Utilisateur": ["JC", "JC"],
        }, index=[3, 9])
        rows = history_table(logs)
        self.assertEqual(list(rows.Action), ["one", "Check-in"])
        self.assertEqual(list(rows.Carte), [
            "https://www.openstreetmap.org/?mlat=-12.1&mlon=0.0#map=16/-12.1/0.0",
            "https://www.openstreetmap.org/?mlat=48.25&mlon=-2.7#map=16/48.25/-2.7",
        ])
        self.assertNotIn("Carte", logs)
        self.assertNotIn("Utilisateur", rows)

    def test_missing_or_invalid_position(self):
        for lat, lon in [(91, 0), (0, -181), ("abc", 1), (None, 0), (1, float("nan"))]:
            self.assertIsNone(osm_url(lat, lon))
        rows = history_table(pd.DataFrame({"Action": ["one"]}))
        self.assertIsNone(rows.Carte.iloc[0])

    def test_only_valid_coords_get_links_and_csv_text_is_escaped(self):
        html = history_html(pd.DataFrame({
            "Latitude": [48, 91], "Longitude": [2, 3], "POI": ["<script>", "Maison"],
        }))
        self.assertEqual(html.count("<a href="), 1)
        self.assertIn("&lt;script&gt;", html)
        self.assertNotIn("<script>", html)

    def test_delayed_parking(self):
        rows = history_table(pd.DataFrame({"Horodatage": ["2026-12-27 21:00:00", "2026-12-25 21:00:00"]}))
        self.assertEqual(list(rows.index), [0, 1])
