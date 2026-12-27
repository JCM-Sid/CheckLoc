# CheckLoc Android

Application Kotlin pour Android 12 ou ultérieur. La surveillance est indépendante
de Chrome. Le service de premier plan écoute les événements de liaison ACL
Bluetooth classique et BLE des appareils associés sélectionnés. Il ne lance
aucune recherche permanente et ne maintient aucune connexion artificielle.

## Installation et premier trajet

1. Depuis Chrome sur le téléphone, ouvrir [CheckLoc](https://checkloc.apps.ddcm.fr/),
   se connecter avec le compte JC et développer « CheckLoc pour Android ».
   Télécharger et installer CheckLoc.apk. Si Android demande l'autorisation
   d'installer depuis Chrome, la révoquer après l'installation.
2. Associer la voiture dans les paramètres Bluetooth Android. Dans CheckLoc Web,
   appuyer sur **Paramètres** en haut à droite pour ouvrir **Stationnement**,
   puis autoriser les appareils à proximité et actualiser la liste. Cocher uniquement
   les périphériques souhaités. L'indication « connecté » est un instantané
   des profils audio et GATT, l'adresse distingue deux noms identiques.
3. Renseigner le compte exact et son jeton individuel, sans préfixe Bearer.
   Le jeton est fourni séparément par l'administrateur. Il reste chiffré sur
   le téléphone avec Android Keystore. Il n'est jamais transmis à la WebView.
4. Appuyer sur « Démarrer la surveillance ». Autoriser la localisation précise
   pendant l'utilisation et les notifications. Le service est démarré depuis
   l'écran visible. La notification permet de l'arrêter même hors de l'application.
5. Connecter la voiture, verrouiller l'écran et couper l'autoradio à l'arrêt.
   Contrôler la notification, puis la dernière ligne dans « CheckLoc Web ».
   La WebView nécessite sa propre connexion Authentik. Éviter de surveiller
   le même véhicule en parallèle avec Tasker.

La perte de liaison déclenche une recherche de position récente pendant 30 s
au maximum et un POST HTTPS vers `/api/positions` avec le statut `one` et le
libellé `Stationnement`. La date UTC, le compte et le nom Bluetooth sont
visibles sur l'écran et dans `adb logcat -s CheckLoc`. Le serveur journalise
la déconnexion lorsque le POST authentifié lui parvient. Vérifier avec
`pm2 logs CheckLoc-API`. Aucun point n'est inventé sans localisation.

Une perte de signal ou une coupure Bluetooth peut déclencher le même événement
qu'un arrêt de véhicule. Les signaux identiques dans les 15 secondes sont
filtrés sauf reconnexion. Les coordonnées sont chiffrées avant envoi dans le stockage privé.
WorkManager reprend les envois en attente avec le même identifiant et la même
heure de déconnexion. Voir le [guide de synchronisation](../doc/bluetooth-connexion.md#synchronisation). Après un
redémarrage ou un arrêt forcé du service, réactiver la surveillance.
« Effacer le compte et le jeton » supprime les préférences natives. Pour fermer
la session Web, se déconnecter aussi dans la WebView.

## Compilation et distribution

JDK 17, SDK 36, Build Tools 35.0.0. Définir ANDROID_HOME ou sdk.dir dans
local.properties. Depuis ce répertoire, exécuter les commandes suivantes.

```bash
./gradlew testDebugUnitTest lintDebug
./sign-release.sh
install -Dm600 app/build/outputs/apk/release/CheckLoc.apk ~/.local/share/checkloc/CheckLoc.apk
```

La première signature crée une clé privée et un mot de passe locaux dans
`~/.config/checkloc/signing/`. Sauvegarder ces deux fichiers dans un stockage
sécurisé hors Git pour signer les futures mises à jour. Augmenter versionCode
à chaque nouvelle distribution. Aucun secret serveur n'est inclus dans l'APK.
