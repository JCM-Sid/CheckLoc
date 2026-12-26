"""Journal partagé entre Streamlit et l'API sur Linux."""
import csv
import fcntl
import os
from datetime import datetime
from pathlib import Path

LOG_FILE = Path(os.getenv("CHECKLOC_LOG_FILE", "log_location.csv"))
ACTIONS = {"start": "Check-in", "end": "Check-out", "one": "one"}
FIELDS = ["Horodatage", "Utilisateur", "POI", "Action", "Latitude",
          "Longitude", "Précision (m)", "Device_Hash"]


def save_position(user, label, action, latitude, longitude, accuracy, device_hash):
    with LOG_FILE.open("a+", encoding="utf-8", newline="") as journal:
        fcntl.flock(journal, fcntl.LOCK_EX)
        journal.seek(0)
        header = next(csv.reader(journal), None)
        if header is not None and header != FIELDS:
            raise ValueError("En-tête du journal incompatible")
        journal.seek(0, os.SEEK_END)
        writer = csv.DictWriter(journal, fieldnames=FIELDS, lineterminator="\n")
        if header is None:
            writer.writeheader()
        row = {
            "Horodatage": datetime.now().strftime("%Y-%m-%d %H:%M:%S"),
            "Utilisateur": user, "POI": label, "Action": action,
            "Latitude": latitude, "Longitude": longitude,
            "Précision (m)": None if accuracy is None else round(accuracy, 1),
            "Device_Hash": device_hash,
        }
        writer.writerow(row)
        return row


def get_positions(user):
    try:
        journal = LOG_FILE.open(encoding="utf-8", newline="")
    except FileNotFoundError:
        return []
    with journal:
        fcntl.flock(journal, fcntl.LOCK_SH)
        return [row for row in csv.DictReader(journal) if row["Utilisateur"] == user]
