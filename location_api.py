"""API de pointage CheckLoc."""
import json
import os
import secrets
from typing import Annotated, Literal

from fastapi import Depends, FastAPI, HTTPException
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from pydantic import BaseModel, ConfigDict, Field

from location_service import ACTIONS, get_positions, save_position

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


class Position(BaseModel):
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
    return save_position(user, position.label, ACTIONS[position.status],
                         position.latitude, position.longitude, position.accuracy, "api")


@app.get("/positions")
def history(user: CurrentUser):
    return get_positions(user)


@app.get("/positions/latest")
def latest(user: CurrentUser):
    rows = get_positions(user)
    if not rows:
        raise HTTPException(404, "Aucune position")
    return rows[-1]
