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

    def test_retry_after_lost_response_and_conflict(self):
        from datetime import datetime
        event = dict(event_id="5c54bf79-1b10-41f8-824e-045eecfba363", accuracy=5.2,
                     bluetooth=dict(name="Auto", disconnected_at="2026-12-27T20:08:25Z"))
        first = self.post(**event)
        self.assertEqual(first.status_code, 201)
        self.assertEqual((first.json()["POI"], first.json()["Action"]), ("Auto", "Stationnement"))
        logs = load_logs(self.path)
        visits, arrivals, departures = pair_visits(logs)
        self.assertEqual((len(visits), arrivals, departures), (0, 0, 0))
        self.assertEqual(summarize_by_poi(logs, visits)["Pointages unitaires"].iloc[0], 1)
        expected = datetime.fromisoformat("2026-12-27T20:08:25+00:00").astimezone()
        self.assertEqual(first.json()["Horodatage"], expected.strftime("%Y-%m-%d %H:%M:%S"))
        retry = self.post(**event)
        self.assertEqual(retry.status_code, 201)
        self.assertEqual(retry.json(), first.json())
        self.assertEqual(self.post(**event, latitude=20).status_code, 409)
        self.assertEqual(len(service.get_positions("a")), 1)

    def test_delayed_point_does_not_replace_latest(self):
        from uuid import uuid4
        for day in ("27", "25"):
            response = self.post(event_id=str(uuid4()), latitude=float(day), bluetooth={
                "name": "Auto", "disconnected_at": f"2026-12-{day}T20:00:00Z"})
            self.assertEqual(response.status_code, 201)
        latest = self.client.get("/positions/latest", headers=self.headers).json()
        self.assertEqual(float(latest["Latitude"]), 27)

    def test_concurrent_redelivery(self):
        from datetime import datetime, timezone
        from uuid import uuid4
        event_id = str(uuid4())
        at = datetime.now(timezone.utc)
        def save(_):
            return service.save_position("a", "Stationnement", "one", 48.0, 2.0, None,
                                         "api", event_id=event_id, occurred_at=at)
        with ThreadPoolExecutor(4) as pool:
            rows = list(pool.map(save, range(16)))
        self.assertTrue(all(row == rows[0] for row in rows))
        self.assertEqual(len(service.get_positions("a")), 1)
