"""Affichage des positions CheckLoc sans modification du journal."""
import pandas as pd


def osm_url(latitude, longitude):
    try:
        lat, lon = float(latitude), float(longitude)
    except (TypeError, ValueError):
        return None
    if not (-90 <= lat <= 90 and -180 <= lon <= 180):
        return None
    return f"https://www.openstreetmap.org/?mlat={lat}&mlon={lon}#map=16/{lat}/{lon}"


def history_table(logs: pd.DataFrame) -> pd.DataFrame:
    columns = ["Horodatage", "Action", "POI", "Latitude", "Longitude"]
    rows = logs.reindex(columns=columns).sort_index(ascending=False).sort_values(
        "Horodatage", ascending=False, kind="stable"
    )
    rows.insert(0, "Carte", [
        osm_url(lat, lon) for lat, lon in zip(rows["Latitude"], rows["Longitude"])
    ])
    return rows


def history_html(logs: pd.DataFrame) -> str:
    """Liens tactiles natifs, avec échappement des données provenant du CSV."""
    from html import escape

    rows = history_table(logs)
    header = "".join(f"<th scope='col'>{column}</th>" for column in rows.columns)
    body = []
    for url, *values in rows.itertuples(index=False, name=None):
        link = (
            f'<a href="{escape(url)}" target="_blank" rel="noopener noreferrer">Voir la carte</a>'
            if pd.notna(url) else "—"
        )
        cells = "".join(
            f"<td>{escape(str(value)) if pd.notna(value) else '—'}</td>"
            for value in values
        )
        body.append(f"<tr><td>{link}</td>{cells}</tr>")
    return f"""
    <style>
    .pointages {{overflow: auto; max-height: 28rem; border: 1px solid #8885; border-radius: .6rem}}
    .pointages table {{border-collapse: separate; border-spacing: 0; width: 100%; font-size: .9rem}}
    .pointages th, .pointages td {{white-space: nowrap; padding: .6rem; text-align: left;
        border: 0; border-bottom: 1px solid #8883}}
    .pointages th {{position: sticky; top: 0; background: var(--st-secondary-background-color, Canvas)}}
    .pointages a {{display: inline-block; padding: .75rem .6rem; margin: -.6rem}}
    </style>
    <div class="pointages" tabindex="0">
      <table aria-label="Historique des pointages">
        <thead><tr>{header}</tr></thead><tbody>{''.join(body)}</tbody>
      </table>
    </div>"""
