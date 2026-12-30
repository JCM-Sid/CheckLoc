import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
from unittest.mock import patch

from fastapi.testclient import TestClient

import location_service
from location_api import app


@unittest.skipUnless(shutil.which("node"), "Node.js requis pour le JavaScriptlet")
class Parking(unittest.TestCase):
    def payload(self, coords):
        script = Path(__file__).resolve().parents[1] / "mobile" / "parking.js"
        return subprocess.check_output([
            "node", "-e", """
            const vm = require("node:vm");
            const context = {
                ...JSON.parse(process.argv[1]),
                global: name => name === "CheckLocUser" ? "JC" : "Voiture",
                writeFile: (path, line, append) => {
                    if (!append || JSON.parse(line).user !== "JC") throw Error("log");
                    context.logged = line.trim();
                },
                setLocal: (name, value) => context[name] = value
            };
            vm.runInNewContext(require("fs").readFileSync(process.argv[3], "utf8"), context);
            if (!context.logged || context.logged !== context.bt_event) throw Error("event");
            vm.runInNewContext(require("fs").readFileSync(process.argv[2], "utf8"), context);
            process.stdout.write(context.parking_body);
            """, json.dumps(coords), str(script), str(script.with_name("disconnect.js"))
        ], text=True)

    def test_disconnect_payload_to_api(self):
        body = self.payload(dict(gl_latitude="48.2", gl_longitude="2.3", gl_accuracy="10"))
        with tempfile.TemporaryDirectory() as folder, patch.object(
            location_service, "LOG_FILE", Path(folder) / "parking.csv"
        ), patch.dict(os.environ, {"CHECKLOC_API_TOKENS": '{"JC":"test"}'}), TestClient(app) as client:
            with patch("builtins.print") as log:
                response = client.post("/positions", json=json.loads(body),
                                       headers={"Authorization": "Bearer test"})
            event = json.loads(log.call_args.args[1])
            self.assertEqual(event, {
                "user": "JC", "bluetooth_name": "Voiture",
                "disconnected_at": json.loads(body)["bluetooth"]["disconnected_at"].replace("Z", "+00:00"),
            })
            self.assertEqual(response.status_code, 201)
            row, = location_service.get_positions("JC")
            self.assertEqual((row["POI"], row["Action"]), ("Voiture", "Stationnement"))
            self.assertEqual((row["Latitude"], row["Longitude"]), ("48.2", "2.3"))

    def test_no_fix(self):
        for lat in ("", "91", "%gl_latitude", None):
            self.assertEqual(self.payload(dict(gl_latitude=lat, gl_longitude="2")), "")
