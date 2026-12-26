# Connexion Bluetooth et stationnement sur Android

[Accueil](../README.md) · [API et serveur](api.md) · [Compilation de l’APK](../android/README.md)

CheckLoc pour Android 12 ou plus récent surveille les appareils Bluetooth
classique et BLE que vous sélectionnez. Une perte de liaison déclenche un
relevé GPS. La surveillance fonctionne indépendamment du navigateur et de
la page d’accueil « CheckLoc Web ».

## 1. Installer l’application

Si l’APK est déjà installé, passer à l’étape 2. Sinon, avec le processus
Streamlit `CheckLoc` en ligne, ouvrir [CheckLoc](https://checkloc.apps.ddcm.fr/)
dans Chrome, se connecter avec `JC`, puis choisir **CheckLoc pour Android**
et **Télécharger CheckLoc.apk**. Installer le fichier. Si Android demande
d’autoriser les installations depuis Chrome, retirer cette autorisation ensuite.

## 2. Choisir la voiture

1. Dans les paramètres Bluetooth d’Android, associer la voiture au téléphone.
2. Depuis **CheckLoc Web** dans l’application Android, appuyer sur
   **Paramètres** en haut à droite pour ouvrir **Stationnement**.
3. Appuyer sur **Autoriser et actualiser les appareils** et autoriser les
   appareils à proximité.
4. Cocher la voiture dans **Appareils associés**. Comparer les adresses
   Bluetooth si plusieurs appareils portent le même nom. L’indication
   « connecté » correspond à l’état relevé lors de la dernière actualisation.

Plusieurs appareils peuvent être cochés. Chacun peut déclencher son propre
enregistrement. Laisser les écouteurs et les autres accessoires décochés.

## 3. Renseigner le compte et le jeton

Pour le compte `JC` sur BV-U-2026, ouvrir un terminal privé sur le serveur.
La commande suivante affiche le jeton existant sans le modifier.

```bash
(
  source ~/.config/checkloc/api.env || exit 1
  printf '%s\n' "${TOKEN:?Jeton absent}"
)
```

| Champ Android | Valeur |
|---|---|
| Identifiant Authentik | `JC`, en majuscules |
| Jeton API personnel | La valeur affichée, sans guillemets, espace ajouté ni préfixe `Bearer` |

Ne saisir ni le mot de passe Authentik ni l’objet JSON complet des jetons.
Pour un autre compte, demander son jeton individuel à l’administrateur.
Ne pas transmettre le secret dans une conversation ou une capture d’écran.
Effacer le presse-papiers après transfert. Android conserve le jeton chiffré
à l’aide d’une clé Android Keystore après le démarrage de la surveillance.

## 4. Démarrer la surveillance

1. Activer le Bluetooth et la localisation du téléphone.
2. Appuyer sur **Démarrer la surveillance** depuis l’écran visible.
3. Autoriser la localisation précise pendant l’utilisation et les notifications.
4. Appuyer sur **Retour à CheckLoc Web** ou utiliser le retour Android.
   Vérifier la notification **CheckLoc · Stationnement**. L’écran peut ensuite
   être verrouillé. Relancer la surveillance après un redémarrage du téléphone
   ou un arrêt forcé du service.

La notification de surveillance active confirme que le téléphone écoute
les événements. Le serveur vérifie le jeton au premier envoi de position.

## 5. Vérifier le premier stationnement

À l’arrêt, connecter la voiture, vérifier que le téléphone a accès à Internet,
puis couper l’autoradio et attendre la perte effective de la liaison Bluetooth.
Cet essai ajoute un vrai point de stationnement.

- Le téléphone affiche le nom Bluetooth, le compte et l’heure de déconnexion
  en UTC. Il cherche une position récente pendant 30 secondes au maximum.
- Il envoie le point à `POST https://checkloc.apps.ddcm.fr/api/positions`
  avec `label=Stationnement` et `status=one`. Le point ne modifie aucune visite.
- La notification **Stationnement enregistré** confirme la réponse HTTP 201.
  Sur le serveur, suivre `pm2 logs CheckLoc-API` et vérifier la ligne
  `[Bluetooth]` puis le résultat du POST.

Sans Streamlit, consulter le dernier point depuis le serveur avec cette
commande. Contrôler le POI, l’action, l’heure et les coordonnées.

```bash
(
  source ~/.config/checkloc/api.env || exit 1
  curl -fsS -H "Authorization: Bearer $TOKEN" http://127.0.0.1:8134/positions/latest
)
```

## Arrêter, modifier ou dépanner

Appuyer sur **Arrêter la surveillance** ou **Arrêter** dans la notification.
Modifier la sélection ou remplacer le jeton, puis redémarrer. **Effacer le
compte et le jeton** efface aussi la sélection locale. La session Web et les
positions déjà enregistrées sur le serveur restent disponibles séparément.

| Symptôme | Vérification |
|---|---|
| Voiture absente | Vérifier l’association Android, le Bluetooth et l’autorisation des appareils à proximité, puis actualiser. |
| Aucune déconnexion | Vérifier l’adresse cochée et la notification. Mettre la musique en pause ne coupe pas nécessairement la liaison. |
| Aucun POST dans les logs | Vérifier la déconnexion sur le téléphone, la localisation précise, le réseau et le [relais HTTPS](api.md). Sans position récente, aucun envoi ne part. |
| Accès refusé | Vérifier la casse de `JC`, le jeton et sa prise en compte par PM2. |
| Envoi non confirmé | Consulter la dernière position avant une nouvelle tentative. L’application ne rejoue pas automatiquement un envoi hors ligne. |
| Points inattendus | Une perte de signal peut suffire. Les événements du même appareil sont filtrés pendant 15 secondes sauf reconnexion. Désactiver les automatisations concurrentes pour la même voiture. |
| Accueil Web indisponible | Si Streamlit est arrêté, la surveillance native reste utilisable. Relancer `CheckLoc` pour retrouver le site. |
