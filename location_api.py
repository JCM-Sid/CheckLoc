"""API de pointage CheckLoc."""
import json
import os
import secrets
from typing import Annotated, Literal

from fastapi import Depends, FastAPI, HTTPException
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from pydantic import AwareDatetime, BaseModel, ConfigDict, Field

from location_service import ACTIONS, EventConflict, get_positions, save_position

app = FastAPI(title="CheckLoc")
bearer = HTTPBearer()


def identify(credentials: Annotated[HTTPAuthorizationCredentials, Depends(bearer)]) -> str:
    tokens = json.loads(os.getenv("CHECKLOC_API_TOKENS", "{}"))
    matches = [
        user for user, token in tokens.items()
        if user and token and secrets.compare_digest(token.encode(), credentials.credentials.encode())
    ]
    if len(matches) != 1:
        raise HTTPException(401, "Jeton invalide", headers={"WWW-Authenticate": "Bearer"})
    return matches[0]


CurrentUser = Annotated[str, Depends(identify)]


class BluetoothDisconnect(BaseModel):
    model_config = ConfigDict(extra="forbid")
    name: str = Field(min_length=1, max_length=248)
    disconnected_at: AwareDatetime


class Position(BaseModel):
    event_id: str | None = Field(default=None, pattern=r"^[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}$")
    bluetooth: BluetoothDisconnect | None = None
    model_config = ConfigDict(extra="forbid", strict=True, allow_inf_nan=False)
    user: str
    label: Literal["Stationnement"]
    status: Literal["start", "end", "one"]
    latitude: float = Field(ge=-90, le=90)
    longitude: float = Field(ge=-180, le=180)
    accuracy: float | None = Field(default=None, ge=0)


@app.get("/health")
def health():
    return {"status": "ok"}


@app.post("/positions", status_code=201)
def record(position: Position, user: CurrentUser):
    if user != position.user:
        raise HTTPException(403, "Utilisateur différent du titulaire du jeton")
    if position.event_id and (not position.bluetooth or position.status != "one"):
        raise HTTPException(422, "Un identifiant exige une déconnexion Bluetooth et le statut one")
    poi, action = position.label, ACTIONS[position.status]
    if position.bluetooth and position.status == "one":
        event = position.bluetooth
        poi, action = event.name, "Stationnement"
        print("[Bluetooth] Déconnexion", json.dumps({
            "disconnected_at": event.disconnected_at.isoformat(timespec="milliseconds"),
            "user": user,
            "bluetooth_name": event.name,
        }), flush=True)
    try:
        return save_position(
            user, poi, action,
            position.latitude, position.longitude, position.accuracy, "api",
            event_id=position.event_id,
            occurred_at=position.bluetooth.disconnected_at if position.event_id else None,
        )
    except EventConflict:
        raise HTTPException(409, "Cet identifiant désigne déjà une autre position") from None


@app.get("/positions")
def history(user: CurrentUser):
    return get_positions(user)


@app.get("/positions/latest")
def latest(user: CurrentUser):
    rows = get_positions(user)
    if not rows:
        raise HTTPException(404, "Aucune position")
    return max(reversed(rows), key=lambda row: row["Horodatage"])
