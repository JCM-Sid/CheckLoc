# CheckLoc

CheckLoc enregistre les positions GPS dans `log_location.csv`. L’application
Android enregistre un point de stationnement à la déconnexion Bluetooth de
la voiture. L’interface Web permet de pointer une arrivée ou un départ et de
consulter l’historique.

Dans l’application Android 1.2, **CheckLoc Web** s’ouvre au démarrage.
Le bouton **Paramètres** en haut à droite ouvre l’écran **Stationnement**.
La surveillance continue après le retour à l’accueil. Garder Streamlit actif
pour afficher l’accueil Web. Les paramètres natifs restent accessibles si le
site est indisponible.

Les points GPS sont conservés sur le téléphone jusqu’à confirmation du serveur.
En cas de panne ou de perte de réseau, consulter **Paramètres → Stationnement**
pour suivre les [envois en attente](doc/bluetooth-connexion.md#synchronisation).

Dans **Mon historique de pointages**, **Voir la carte** ouvre OpenStreetMap
avec un repère aux coordonnées de la ligne. Les lignes sans coordonnées
valides restent visibles sans lien. Les liens sont calculés à l’affichage.

## Guides

- [Connexion Bluetooth sur Android](doc/bluetooth-connexion.md) — installation, choix du véhicule, jeton et premier essai.
- [API de positions](doc/api.md) — routes, authentification, exemples, PM2 et diagnostic.
- [Compilation et signature de l’APK](android/README.md).
- [Automatisation facultative avec Tasker](mobile/README.md).

## Quels services garder sur le serveur ?

**Pour le stationnement depuis l’APK déjà installé, seul `CheckLoc-API` est
nécessaire parmi les processus PM2 de CheckLoc.** Nginx Proxy Manager et le
socket utilisateur `checkloc-proxy.socket` doivent rester disponibles.

| Processus PM2 | Port | Fonctions |
|---|---|---|
| `CheckLoc-API` (8) | 8134 | Réception des positions Android, journal CSV et API locale |
| `CheckLoc` (6) | 8520 | Site Streamlit, accueil « CheckLoc Web », pointage manuel, historique Web et téléchargement de l’APK |

Les numéros correspondent au serveur BV-U-2026 et peuvent changer. Utiliser
les noms pour les commandes. Pour essayer le mode Android seul, arrêter
l’interface Web après installation de l’APK. Les autres utilisateurs du site
perdent aussi l’accès pendant cet arrêt.

```bash
pm2 stop CheckLoc
pm2 status
curl -fsS http://127.0.0.1:8134/health
systemctl --user is-active checkloc-proxy.socket
```

Pour rétablir l’interface Web, lancer `pm2 restart CheckLoc`. Pour conserver
le mode Android seul après redémarrage, voir le [guide API](doc/api.md).

## Installation Python sur le serveur

Depuis la racine du dépôt, installer Python 3.10 ou plus récent et les
dépendances avec `uv sync`. Le projet déclare ses dépendances et commandes
dans `pyproject.toml`. Avec pip, activer un environnement virtuel et lancer
`pip install .`. Le [guide API](doc/api.md) décrit le lancement de FastAPI.

## Interface Web facultative

Configurer Authentik dans `.streamlit/secrets.toml` avec les sections
`[auth]` et `[auth.authentik]`. Conserver les secrets hors du dépôt.
`app_simpleauth.py` est une ancienne version de référence sans Authentik.

### Premier démarrage de Streamlit avec PM2

Depuis la racine du projet, initialisez le processus PM2 avec :

```bash
pm2 start /home/jch_m/Proj/CheckLoc/.venv/bin/streamlit \
  --name "CheckLoc" \
  --cwd /home/jch_m/Proj/CheckLoc \
  --interpreter /home/jch_m/Proj/CheckLoc/.venv/bin/python \
  -- run /home/jch_m/Proj/CheckLoc/app.py \
  --server.port 8520 \
  --server.address 0.0.0.0
```

L'interpréteur Python de l'environnement `.venv` doit être indiqué explicitement
à PM2 ; `--interpreter python3` peut sélectionner un Python système qui ne
contient pas les dépendances du projet. L'application écoute sur le port `8520`.
Le répertoire de travail est fixé à la racine du projet afin que les chemins
relatifs, notamment celui de `log_location.csv`, pointent au bon endroit.

Commandes utiles pour gérer le processus :

```bash
pm2 status
pm2 logs CheckLoc
pm2 restart CheckLoc
```

## Analyse et visualisation des POI

`analyse_poi.py` lit les pointages, génère une carte interactive et exporte des
statistiques par POI. Après avoir enregistré des pointages, lancez depuis la
racine du projet :

```bash
uv run analyse-poi
```

Par défaut, le script lit `log_location.csv` et crée dans `analyse_result/` :

- `carte_poi.html` : carte Folium avec marqueurs regroupés par POI. Les fenêtres
  des marqueurs affichent la fréquence des arrivées, la durée moyenne, le
  nombre de pointages à ces coordonnées et la précision GPS moyenne.
- `statistiques_poi.csv` : fréquence des check-ins et statistiques de durée
  (nombre de visites appariées, moyenne, médiane et durée totale en minutes).

Les durées sont calculées en associant les check-ins et check-outs du même
utilisateur et du même POI. Les pointages sans événement correspondant sont
signalés et ne contribuent pas aux durées. La fréquence, elle, compte tous les
check-ins.

Les chemins d'entrée et de sortie peuvent être remplacés :

```bash
uv run analyse-poi \
  --input chemin/vers/pointages.csv \
  --map-output analyse_result/carte_poi.html \
  --stats-output analyse_result/statistiques_poi.csv
```

Le CSV doit contenir les colonnes `Horodatage`, `Utilisateur`, `POI`, `Action`,
`Latitude` et `Longitude`. `Action` accepte `Check-in`, `Check-out`, `one` et `Stationnement`.
Pour une déconnexion Bluetooth, `POI` contient le nom du périphérique.
Les points `one` et `Stationnement` sont comptés séparément et ne modifient aucune durée de visite.
`Précision (m)` est facultative ; en son absence, les précisions ne sont pas
disponibles dans les résultats.
Les lignes dont le POI est vide sont ignorées avec un avertissement ; les autres
données manquantes ou invalides restent signalées comme une erreur.
