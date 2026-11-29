# Grosses Têtes – appli perso (version 0.1)

## Ce que fait l'appli

- Ne montre que les **intégrales du lundi au vendredi** (pas les best-of, extraits, pépites, ni les rediffusions du week-end).
- **Reprend à la seconde près** là où tu t'es arrêté (position enregistrée toutes les 5 secondes).
- Quand une émission est finie, l'appli passe à la **suivante** à la prochaine ouverture.
- **Télécharge tout seul** l'émission à reprendre et la plus récente, toutes les 2 heures, **en Wi-Fi uniquement**.
  Le bouton « Actualiser » force la mise à jour et le téléchargement, même en 4G/5G.
- Si l'émission n'est pas encore téléchargée, elle est lue en direct depuis internet.
- **Lecture automatique à l'ouverture** : « OK Google, ouvre Grosses Têtes » relance l'émission.
- Contrôles dans la notification, sur l'écran verrouillé, au casque Bluetooth et dans la voiture ; pause automatique si le casque est débranché.
- Boutons −30 s / +30 s.

## Installation (une seule fois, environ 20 minutes)

1. **Installer Android Studio** sur ton PC : https://developer.android.com/studio (gratuit). Accepte les réglages proposés par défaut au premier lancement.
2. **Dézipper** `GrossesTetes.zip`, puis dans Android Studio : *File → Open…* et choisis le dossier `GrossesTetes`.
   Attends la fin de la synchronisation (barre en bas à droite, quelques minutes la première fois).
   Si Android Studio propose de mettre à jour le « Android Gradle Plugin », tu peux refuser.
3. **Préparer le téléphone** :
   - *Paramètres → À propos du téléphone* : appuie 7 fois sur **Numéro de build** (« Vous êtes développeur »).
   - *Paramètres → Système → Options pour les développeurs* : active **Débogage USB**.
   - Branche le téléphone au PC en USB et accepte l'autorisation qui s'affiche.
4. Dans Android Studio, ton téléphone apparaît en haut. Clique sur le **triangle vert ▶ (Run)**.
   L'appli s'installe et se lance.

**Sans câble** : *Build → Build App Bundle(s) / APK(s) → Build APK(s)*, puis clique sur « locate ».
Copie le fichier `app-debug.apk` sur le téléphone, ouvre-le et autorise l'installation.

## Réglage conseillé sur le téléphone

Certains téléphones (Samsung, Xiaomi, Huawei…) bloquent les tâches de fond pour économiser la batterie.
Pour que le téléchargement automatique marche bien :
*Paramètres → Applications → Grosses Têtes → Batterie* → **Sans restriction**.

## Changer le nom de l'appli

Fichier `app/src/main/res/values/strings.xml`, ligne :

    <string name="app_name">Grosses Têtes</string>

Remplace le texte, puis refais ▶ Run. C'est ce nom qu'il faudra dire à « OK Google, ouvre … ».

## Où est quoi (pour les évolutions)

| Fichier | Rôle |
|---|---|
| `Feed.kt` | Lecture du flux RSS et **règle de tri** des émissions |
| `Store.kt` | Mémorisation des positions, choix de l'émission à reprendre, téléchargements |
| `RefreshWorker.kt` | Mise à jour et téléchargement automatiques |
| `PlaybackService.kt` | Lecteur audio en arrière-plan |
| `MainActivity.kt` | Écran principal |
| `App.kt` | Fréquence de la mise à jour automatique (2 h, Wi-Fi) |
