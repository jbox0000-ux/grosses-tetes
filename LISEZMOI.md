# Grosses Têtes – appli perso (version 0.6)

## Ce que fait l'appli

- Ne montre que les **intégrales du lundi au vendredi** (pas les best-of, extraits, pépites, ni les rediffusions du week-end).
- **Suivi de lecture continu** : la position est écrite sur le téléphone toutes les 7 secondes, ainsi qu'à chaque pause, coupure réseau ou fermeture.
  Même après un plantage, un arrêt forcé ou une batterie vide, l'appli reprend sur l'émission en cours, 3 secondes avant l'endroit où tu t'étais arrêté.
- Quand une émission est finie (ou arrêtée dans sa dernière minute), l'appli passe à la **suivante** dans l'ordre de diffusion.
- **Cache glissant** autour de l'émission en cours (n) : n, les **3 suivantes** (n+1 à n+3) et la **précédente** (n-1) restent sur le téléphone.
  Dès que tu passes à l'émission suivante, la n-2 est supprimée et une nouvelle émission est téléchargée.
  Cela occupe environ 500 Mo (5 émissions d'environ 100 Mo).
- **Pas d'historique** : les émissions n-2 et plus anciennes disparaissent de « Mes émissions », avec leur position d'écoute.
- **Menu « Choisir l'émission en cours »** (icône ☰ en haut à droite) : toutes les intégrales du flux, sans limite de date. L'émission choisie devient l'émission en cours, en pause, et le cache se recale autour d'elle.
- **Thème rouge** et icône **GT**, à l'identique de l'aperçu.
- **Mes émissions** dans l'ordre de diffusion (l'émission en cours en 2e ligne), avec une séparation rouge entre deux semaines.
- Sur chaque ligne : **pourcentage écouté**, date, étiquette (n-1, en cours, n+1…), durée, petite icône du fichier, puis les **invités** sur 2 lignes (3 lignes pour l'émission en cours, dans le bandeau rouge).
- **Appui long de 5 s** sur une émission : marquée comme écoutée (ou de nouveau non écoutée).
- **Minuteur de sommeil** (icône lune) : 15, 30, 60 minutes ou fin de l'émission.
- **Retour à l'endroit quitté** : après un changement d'émission ou un saut de plus de 5 min, un bandeau propose de revenir pendant 10 min (appui court : retour ; maintenu 5 s : fermé). Le cache de l'émission quittée est gardé pendant ce temps.
- **Jamais de lecture en ligne** : une émission pas encore téléchargée l'est en priorité (même en 4G), la lecture démarre dès que le fichier est prêt.
- **Reprise** : 3 s de recul, 15 s après plus d'une heure de pause.
- **Place libre** : sous 1 Go, seules l'émission en cours et la suivante sont téléchargées.
- **Journal** : appui long sur l'icône GT.
- **Notification / écran verrouillé** : icône GT, date, invités, boutons −30 s / +30 s.
- **Nouvelle version** : un bandeau « Installer » apparaît dans l'appli quand une version plus récente existe.
- **Enchaînement** : à la fin d'une émission, la suivante démarre après 10 secondes, avec un bouton « Annuler ». Fonctionne aussi écran éteint.
- **En cas de retard** : le flux ne garde qu'environ 9 intégrales (2 semaines). Toute émission non écoutée qui va bientôt en sortir est téléchargée, même au-delà de n+3, et reste sur le téléphone après sa disparition du flux.
- Téléchargements **en Wi-Fi uniquement**, vérifiés toutes les 2 heures et à chaque changement d'émission.
  Le bouton « Actualiser » force la mise à jour et le téléchargement, même en 4G/5G.
- Si l'émission n'est pas encore téléchargée, elle est lue en direct depuis internet.
- **Jamais de lecture automatique** : à l'ouverture (« OK Google, ouvre Grosses Têtes »), l'émission en cours est prête à la bonne seconde, en pause. Le bouton ▶ lance la lecture.
- **Écran allumé 5 minutes** quand l'appli est ouverte (le délai repart à chaque appui sur l'écran).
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
