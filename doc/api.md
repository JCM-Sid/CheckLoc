# API de positions CheckLoc

[Accueil](../README.md) · [Configuration du téléphone](bluetooth-connexion.md)

## Chemin d’une position

L’application Android appelle directement
`POST https://checkloc.apps.ddcm.fr/api/positions`. Nginx Proxy Manager
transmet cette route exacte, sans barre oblique finale, au socket Unix
`/data/checkloc-api.sock` du conteneur. Le service utilisateur
`checkloc-proxy.service` relaie la requête vers FastAPI sur
`127.0.0.1:8134/positions`. Streamlit ne participe pas à cet envoi.

[Configuration Nginx](../deploy/positions.nginx.conf) ·
[Socket](../deploy/checkloc-proxy.socket) · [Relais](../deploy/checkloc-proxy.service)

## Routes locales

Base sur le serveur Linux : `http://127.0.0.1:8134`. La documentation interactive
est disponible sur `/docs`. Seul le POST possède une route HTTPS dédiée.

| Méthode et chemin | Authentification | Réponse |
|---|---|---|
| `GET /health` | Aucune | 200 et `{"status":"ok"}` si FastAPI répond |
| `POST /positions` | Bearer | 201 et ligne enregistrée |
| `GET /positions` | Bearer | 200 et lignes du titulaire du jeton, dans l’ordre du journal, ou `[]` |
| `GET /positions/latest` | Bearer | 200 et position la plus récente par horodatage de ce compte, ou 404 si aucune |

Les lectures portent sur tous les pointages du compte, y compris les arrivées
et départs manuels. La dernière ligne peut donc correspondre à un autre lieu.

## Authentification

FastAPI lit `CHECKLOC_API_TOKENS`, un objet JSON qui associe chaque nom
Authentik exact à un jeton personnel unique. La configuration est manuelle.
Un compte supprimé dans Authentik doit aussi être retiré de cette table.
L’API compare le champ `user` au titulaire du jeton en respectant la casse.

Sur BV-U-2026, le fichier privé `~/.config/checkloc/api.env` contient déjà
la table et la variable `TOKEN` du compte JC. Conserver le fichier cible
avec les permissions 600, hors du dépôt. Les clients utilisent l’en-tête
`Authorization: Bearer <jeton>`. Le formulaire Android ajoute le préfixe.

Pour une **nouvelle installation** avec un seul compte, créer le fichier
uniquement s’il n’existe pas. Pour plusieurs comptes, conserver les entrées
existantes et générer un secret distinct pour chacun.

```bash
(
  set -eC
  umask 077
  mkdir -p ~/.config/checkloc
  token=$(python3 -c 'import secrets; print(secrets.token_urlsafe(32))')
  printf 'export TOKEN="%s"\nexport CHECKLOC_API_TOKENS=\x27{"JC":"%s"}\x27\n' \
    "$token" "$token" > ~/.config/checkloc/api.env
)
```

## Démarrer et gérer FastAPI

Après `uv sync`, exécuter depuis la racine du projet uniquement si le processus
n’existe pas encore. Le répertoire de travail détermine le chemin par défaut
du journal. Pour le changer, définir `CHECKLOC_LOG_FILE` avec le même chemin
absolu dans les deux processus si Streamlit est utilisé.

```bash
(
  source ~/.config/checkloc/api.env || exit 1
  unset TOKEN
  export CHECKLOC_API_TOKENS="${CHECKLOC_API_TOKENS:?Configuration manquante}"
  pm2 start "$PWD/.venv/bin/python" --name CheckLoc-API --cwd "$PWD" \
    --interpreter none -- -m uvicorn location_api:app --host 127.0.0.1 --port 8134
)
```

Après modification des jetons, recharger l’environnement PM2 et remplacer
le jeton sur les téléphones concernés.

```bash
(
  source ~/.config/checkloc/api.env || exit 1
  unset TOKEN
  export CHECKLOC_API_TOKENS="${CHECKLOC_API_TOKENS:?Configuration manquante}"
  pm2 restart CheckLoc-API --update-env
)
```

Pour exploiter uniquement l’APK déjà installé, `pm2 stop CheckLoc` permet un
essai réversible. L’interface Web et le téléchargement depuis le site seront
indisponibles. Pour rendre ce choix durable, après validation, retirer
uniquement l’entrée Streamlit avec `pm2 delete CheckLoc`, contrôler toute
la liste avec `pm2 status` puis lancer `pm2 save`. Cette dernière commande
sauvegarde la liste PM2 de l’utilisateur, y compris ses autres applications.
La restauration au démarrage suppose que PM2 démarre avec le serveur.
Pour recréer l’entrée supprimée, suivre le [README](../README.md).

## Corps JSON du POST

| Champ | Valeurs acceptées |
|---|---|
| `user` | Nom exact du compte, par exemple `JC` |
| `label` | `Stationnement` |
| `status` | `start` pour une arrivée, `end` pour un départ, `one` pour un point indépendant |
| `latitude`, `longitude` | Nombres entre −90 et 90, et entre −180 et 180, respectivement |
| `accuracy` | Facultatif, précision en mètres, positive ou nulle |
| `event_id` | UUID v4 en minuscules, facultatif. Réservé aux points `one` avec `bluetooth`. Conserver la même valeur à chaque tentative. |
| `bluetooth` | Facultatif. Si présent, fournir `name` (1 à 248 caractères) et `disconnected_at` (date et heure avec fuseau) |

Exemple de données fictives. Envoyer ce corps à l’API de production ajouterait
une ligne réelle au journal.

```json
{
  "user": "JC",
  "event_id": "5c54bf79-1b10-41f8-824e-045eecfba363",
  "label": "Stationnement",
  "status": "one",
  "latitude": 48.2,
  "longitude": 2.3,
  "accuracy": 10,
  "bluetooth": {
    "name": "Voiture",
    "disconnected_at": "2026-12-26T18:24:30Z"
  }
}
```

Pour un POST `one` avec `bluetooth`, le CSV et l’historique affichent le nom du périphérique dans `POI` et `Stationnement` dans `Action`. Sans Bluetooth, le point unitaire conserve l’action `one`.

Le CSV contient l’heure locale du serveur à l’écriture, l’utilisateur, le POI,
l’action (`Check-in`, `Check-out`, `one` ou `Stationnement`), la latitude, la longitude, la
précision arrondie au dixième et `Device_Hash` égal à `api`. Pour un point
`one`, le nom Bluetooth et l’heure de déconnexion du téléphone figurent dans
les logs si fournis. Le serveur écrit ce log avant le CSV. Le code 201 confirme
l’enregistrement. Ces règles s’appliquent aux anciens clients sans `event_id`,
pour lesquels répéter le POST peut créer un doublon.

Avec `event_id` (Android 1.2), l’horodatage du CSV est celui de la déconnexion,
converti à l’heure locale du serveur, à la seconde. La colonne `Device_Hash`
contient `api:<event_id>`. La recherche de cette clé par utilisateur et l’écriture
partagent un verrou exclusif. Une nouvelle tentative identique retourne 201
avec la ligne existante. Une position différente réutilisant la même clé retourne
409. Cette protection dure tant que la ligne est conservée dans le journal.
L’historique Web et `/positions/latest` tiennent compte de la date du point,
même si la synchronisation se fait dans le désordre.

## Contrôles sans écriture de position

Sur le serveur, la dernière commande affiche des données de localisation.
Utiliser un terminal privé.

```bash
curl -fsS http://127.0.0.1:8134/health
systemctl --user is-active checkloc-proxy.socket
curl -sS -o /dev/null -w '%{http_code}\n' -H 'Content-Type: application/json' \
  -d '{}' https://checkloc.apps.ddcm.fr/api/positions
(
  source ~/.config/checkloc/api.env || exit 1
  curl -fsS -H "Authorization: Bearer $TOKEN" http://127.0.0.1:8134/positions/latest
)
```

Le POST sans jeton doit renvoyer **401**. Pour suivre les événements, lancer
`pm2 logs CheckLoc-API`. Les tests isolés se lancent depuis la racine avec
`uv run python -m unittest discover -s tests -v`.

| Résultat | Diagnostic |
|---|---|
| 401 | Jeton absent, invalide ou associé à plusieurs comptes |
| 403 | Le nom du POST diffère du titulaire du jeton |
| 405 | Méthode autre que POST sur la route HTTPS |
| 413 | Corps supérieur à 8 Kio sur le proxy |
| 422 | Champs manquants, inattendus ou invalides |
| 502 ou connexion refusée | Vérifier Nginx, le socket et FastAPI. Un échec sur la seule page d’accueil peut venir de Streamlit arrêté. |
