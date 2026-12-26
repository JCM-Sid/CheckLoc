import os
import tempfile
import unittest
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from unittest.mock import patch

from fastapi.testclient import TestClient

import location_service as service
from analyse_poi import create_map, load_logs, pair_visits, summarize_by_poi
from location_api import app


class Positions(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.path = Path(directory.name) / "test.csv"
        for change in (
            patch.object(service, "LOG_FILE", self.path),
            patch.dict(os.environ, {"CHECKLOC_API_TOKENS": '{"a":"alpha","b":"beta"}'}),
        ):
            change.start()
            self.addCleanup(change.stop)
        self.client = TestClient(app)
        self.addCleanup(self.client.close)
        self.headers = {"Authorization": "Bearer alpha"}
        self.data = dict(user="a", label="Stationnement", status="one",
                         latitude=48.2, longitude=2.3)

    def post(self, **changes):
        return self.client.post("/positions", headers=self.headers, json=self.data | changes)

    def test_isolation(self):
        self.assertEqual(self.client.get("/health").status_code, 200)
        self.assertIn(self.client.get("/positions").status_code, (401, 403))
        self.assertEqual(self.post(user="b").status_code, 403)
        self.assertEqual(self.post().status_code, 201)
        other = {"Authorization": "Bearer beta"}
        self.assertEqual(self.client.get("/positions", headers=other).json(), [])
        self.assertEqual(self.client.get("/positions/latest", headers=other).status_code, 404)
        latest = self.client.get("/positions/latest", headers=self.headers).json()
        self.assertEqual(latest["Action"], "one")
        self.assertEqual(len(service.get_positions("a")), 1)

    def test_token_rotation_and_case(self):
        with patch.dict(os.environ, {"CHECKLOC_API_TOKENS": '{"JC":"new-token"}'}):
            self.assertEqual(self.post().status_code, 401)
            self.headers = {"Authorization": "Bearer new-token"}
            self.assertEqual(self.post(user="jc").status_code, 403)
            self.assertEqual(self.post(user="JC").status_code, 201)
            self.assertEqual(len(service.get_positions("JC")), 1)

    def test_invalid(self):
        for changes in (dict(latitude=91), dict(longitude=-181), dict(accuracy=-1),
                        dict(status="stop"), dict(label=""), dict(latitude=None)):
            self.assertEqual(self.post(**changes).status_code, 422)
        self.assertFalse(self.path.exists())

    def test_visits(self):
        for status in ("start", "one", "end"):
            self.assertEqual(self.post(status=status).status_code, 201)
        logs = load_logs(self.path)
        self.assertEqual(list(logs.Action), ["Check-in", "one", "Check-out"])
        visits, arrivals, departures = pair_visits(logs)
        self.assertEqual((len(visits), arrivals, departures), (1, 0, 0))
        summary = summarize_by_poi(logs, visits)
        self.assertEqual(summary["Pointages unitaires"].iloc[0], 1)

    def test_concurrent_single_points(self):
        def write(i):
            service.save_position("a", "Stationnement", "one", 48, 2, None, "api")
        with ThreadPoolExecutor(4) as pool:
            list(pool.map(write, range(16)))
        logs = load_logs(self.path)
        visits, arrivals, departures = pair_visits(logs)
        self.assertEqual((len(logs), len(visits), arrivals, departures), (16, 0, 0, 0))
        create_map(logs, summarize_by_poi(logs, visits), self.path.with_suffix(".html"))
