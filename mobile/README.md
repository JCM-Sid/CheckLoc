# Stationnement avec Android et Tasker

Le téléphone détecte la perte de connexion à la voiture. La tâche de sortie
appelle directement le webhook CheckLoc. Aucune écoute Bluetooth sur le serveur.

## Préparer l’accès

Le serveur écoute sur sa boucle locale. Depuis le téléphone, utiliser une URL
HTTPS de confiance qui relaie les requêtes vers `127.0.0.1:8134` sur le serveur,
par exemple via un proxy inverse sur un réseau privé accessible en mobilité.
Ne pas exposer le port HTTP directement. Vérifier depuis le navigateur du
téléphone, Wi-Fi coupé, que le chemin `/health` renvoie `{"status":"ok"}`.

Dans Tasker, autoriser les appareils à proximité et la localisation précise
en arrière-plan. Créer ces variables globales localement, sans les partager
dans un export ou des captures de journaux.

| Variable | Valeur |
|---|---|
| `%CheckLocUrl` | URL HTTPS complète terminée par `/positions` |
| `%CheckLocUser` | Identifiant exact, par exemple `JC` |
| `%CheckLocBluetooth` | Nom exact du périphérique associé à ce profil, par exemple `Renault` |
| `%CheckLocToken` | Jeton personnel seul, sans le préfixe Bearer |

## Créer le profil

1. Créer un profil **État → Réseau → BT Connected**. Choisir l’adresse
   Bluetooth du système audio de la voiture parmi les appareils associés.
   Ne pas laisser le filtre vide, sinon un casque pourrait déclencher un point.
2. Associer une tâche d’entrée avec une action **Stop**, puis ajouter par
   appui long une **tâche de sortie** nommée « Stationnement ».
3. Dans cette tâche de sortie, ajouter les actions ci-dessous dans l’ordre.

| Action | Réglage |
|---|---|
| JavaScriptlet | Coller [disconnect.js](disconnect.js) en premier, sortie automatique activée, continuer après erreur |
| [Get Location v2](https://tasker.joaoapps.com/userguide/en/help/ah_get_current_location.html) | Délai de 30 s, position récente, continuer après erreur pour pouvoir signaler un échec |
| [JavaScriptlet](https://tasker.joaoapps.com/userguide/en/javascript.html) | Coller le contenu de [parking.js](parking.js), sortie automatique activée |
| Si `%parking_body` est vide ou non définie | Afficher une notification « Position ou utilisateur indisponible », puis **Stop** et **Fin Si** |
| [HTTP Request](https://tasker.joaoapps.com/userguide/en/help/ah_http_request.html) | Méthode POST, URL `%CheckLocUrl`, corps `%parking_body`, délai 15 s, validation TLS active, redirections désactivées, continuer après erreur |
| Si `%http_response_code` est absent ou différent de 201 | Afficher une notification « Stationnement non confirmé » avec le code HTTP, puis **Fin Si** |

Saisir les deux lignes suivantes dans les en-têtes HTTP.

```text
Authorization:Bearer %CheckLocToken
Content-Type:application/json
```

Le script utilise les variables locales de localisation et prépare un point
`Stationnement` de statut `one`. Le jeton reste séparé du corps JSON.

## Vérifier

Avec le téléphone connecté à la voiture, couper le système audio à l’arrêt.
Vérifier avec `GET /positions/latest` et le même jeton que la dernière ligne
contient le bon lieu, l’action `one` et l’heure du test. Une déconnexion
d’écouteurs ne doit rien enregistrer. Un essai réel écrit dans le journal.

Un décrochage Bluetooth temporaire peut aussi produire un point. Sans réseau,
la tâche ne rejoue pas le POST. Vérifier la dernière position avant une relance
manuelle pour éviter les doublons.

Les tests du dépôt utilisent Node.js pour simuler les variables Tasker, puis
FastAPI et un journal temporaire. Ils ne simulent pas la radio du téléphone.


## Journal Bluetooth

Le premier JavaScriptlet horodate la sortie du profil en UTC avant la recherche
GPS. Autoriser Tasker à écrire dans le dossier `Tasker` pour retrouver une
ligne par événement dans `Tasker/checkloc-bluetooth.log`, même sans GPS ou
réseau. Le nom provient du paramètre du profil, à actualiser si le véhicule
change de nom. Ce fichier contient le nom du compte et du véhicule.

Après réception du POST authentifié, `pm2 logs CheckLoc-API` affiche également
la déconnexion avec l’heure du téléphone. Les appels sans métadonnées Bluetooth
restent compatibles et ne produisent pas cette ligne.
