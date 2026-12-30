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


class EventConflict(Exception):
    """Le téléphone a réutilisé un identifiant pour un point différent."""


def save_position(user, label, action, latitude, longitude, accuracy, device_hash,
                  *, event_id=None, occurred_at=None):
    with LOG_FILE.open("a+", encoding="utf-8", newline="") as journal:
        fcntl.flock(journal, fcntl.LOCK_EX)
        journal.seek(0)
        header = next(csv.reader(journal), None)
        if header is not None and header != FIELDS:
            raise ValueError("En-tête du journal incompatible")
        timestamp = (occurred_at.astimezone() if occurred_at else datetime.now()).strftime(
            "%Y-%m-%d %H:%M:%S"
        )
        precision = None if accuracy is None else round(accuracy, 1)
        if event_id:
            # La clé et le point sont écrits ensemble, sous le même verrou interprocessus.
            device_hash = f"api:{event_id}"
            for saved in csv.DictReader(journal, fieldnames=FIELDS):
                if saved["Utilisateur"] != user or saved["Device_Hash"] != device_hash:
                    continue
                if (saved["Horodatage"] != timestamp or saved["POI"] != label
                        or saved["Action"] != action or float(saved["Latitude"]) != latitude
                        or float(saved["Longitude"]) != longitude
                        or saved["Précision (m)"] != ("" if precision is None else str(precision))):
                    raise EventConflict
                return dict(saved, Latitude=latitude, Longitude=longitude, **{"Précision (m)": precision})
        journal.seek(0, os.SEEK_END)
        writer = csv.DictWriter(journal, fieldnames=FIELDS, lineterminator="\n")
        if header is None:
            writer.writeheader()
        row = {
            "Horodatage": timestamp,
            "Utilisateur": user, "POI": label, "Action": action,
            "Latitude": latitude, "Longitude": longitude,
            "Précision (m)": precision,
            "Device_Hash": device_hash,
        }
        writer.writerow(row)
        journal.flush()
        os.fsync(journal.fileno())
        return row


def get_positions(user):
    try:
        journal = LOG_FILE.open(encoding="utf-8", newline="")
    except FileNotFoundError:
        return []
    with journal:
        fcntl.flock(journal, fcntl.LOCK_SH)
        return [row for row in csv.DictReader(journal) if row["Utilisateur"] == user]
