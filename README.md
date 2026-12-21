<p align="center"><img src="docs/icone.png" width="96" alt="Icône GT"></p>

<h1 align="center">Grosses Têtes – lecteur d'intégrales</h1>

<p align="center">
Une appli Android simple pour écouter <b>les intégrales des Grosses Têtes</b> en semaine,<br>
reprendre <b>exactement là où on s'est arrêté</b>, et ne jamais attendre un téléchargement.
</p>

<p align="center">
<a href="https://github.com/jbox0000-ux/grosses-tetes/releases/latest/download/GrossesTetes.apk"><b>⬇ Télécharger la dernière version (APK)</b></a>
 · <a href="CHANGELOG.md">Notes de versions</a>
</p>

> Appli **personnelle et non officielle**. Elle n'est ni éditée, ni soutenue, ni affiliée à RTL ou aux Grosses Têtes.
> Elle lit le **flux RSS public** du podcast, comme n'importe quelle appli de podcasts, et ne redistribue aucun contenu.

---

## Pourquoi cette appli

Les applis de podcasts mélangent les intégrales, les best-of, les extraits et les rediffusions du week-end, et reprennent mal la lecture. Celle-ci ne fait qu'une chose, de façon fiable :

- **ne garder que les intégrales du lundi au vendredi** ;
- **les avoir toujours sur le téléphone**, prêtes à écouter, même sans réseau ;
- **reprendre à la seconde près**, même après un plantage ou une batterie vide.

## Captures

<p align="center">
<img src="docs/ecran-principal.png" width="260" alt="Écran principal">
<img src="docs/menu-emissions.png" width="260" alt="Menu de choix de l'émission">
<img src="docs/bandeau-retour.png" width="260" alt="Bandeau de retour à l'endroit quitté">
</p>
<p align="center"><sub>Captures de la maquette validée, avec des positions d'écoute d'exemple. L'appli reprend la même présentation.</sub></p>

## Fonctions

**Écoute**
- Tri automatique : seules les émissions « L'INTÉGRALE – Émission du lundi… au vendredi… » sont gardées. Les best-of, extraits, « immanquables » et rediffusions du week-end sont écartés.
- Reprise à la seconde près : la position est enregistrée toutes les 7 s et à chaque pause, coupure ou fermeture. À la reprise, l'appli recule de 3 s, ou de 15 s après plus d'une heure de pause.
- **Jamais de lecture automatique** à l'ouverture : l'émission en cours est prête, en pause, et c'est le bouton ▶ qui lance la lecture.
- **Enchaînement** : à la fin d'une émission, la suivante démarre après 10 s, avec un bouton « Annuler ».
- **Minuteur de sommeil** : 15, 30 ou 60 minutes, ou fin de l'émission.
- **Retour à l'endroit quitté** : après un changement d'émission ou un saut de plus de 5 minutes, un bandeau propose de revenir pendant 10 minutes. Un appui court ramène à l'endroit quitté, un appui maintenu 5 s ferme le bandeau.
- Boutons −30 s / +30 s dans l'appli, la notification, l'écran verrouillé et la voiture (Bluetooth).
- Pause automatique quand le casque est débranché ou le Bluetooth coupé.
- L'écran reste allumé 5 minutes quand l'appli est ouverte.
- « OK Google, ouvre Grosses Têtes » ouvre l'appli sur l'émission en cours.

**Liste « Mes émissions »**
- Ordre de diffusion : l'émission précédente, l'émission en cours (toujours en 2e ligne), puis toutes les suivantes.
- Séparation rouge entre deux semaines.
- Sur chaque ligne : pourcentage écouté, date, étiquette (n-1, en cours, n+1…), durée, état du fichier, et invités sur 2 lignes.
- Appui long de 5 s sur une émission : marquée comme écoutée, ou de nouveau non écoutée.
- Menu ☰ : choisir l'émission en cours parmi toutes les intégrales disponibles (environ 2 semaines).
- Pas d'historique avant n-1 : les émissions plus anciennes disparaissent de la liste, avec leur position.

**Téléchargements**
- **Cache glissant** : la précédente, l'émission en cours et les 3 suivantes restent sur le téléphone, soit environ 500 Mo. Les plus anciennes sont supprimées au fur et à mesure.
- Téléchargement automatique en Wi-Fi, toutes les 2 heures et à chaque changement d'émission.
- **Lecture uniquement depuis un fichier téléchargé** : une émission demandée qui n'est pas encore sur le téléphone est téléchargée en priorité (y compris en 4G/5G pour celle-là seulement), et la lecture démarre dès qu'elle est prête.
- En cas de retard d'écoute, toute émission non écoutée qui va bientôt sortir du flux est téléchargée et gardée, pour n'en perdre aucune.
- En dessous de 1 Go de place libre, seules l'émission en cours et la suivante sont téléchargées.

**Entretien**
- **Nouvelle version** : un bandeau « Installer » apparaît dans l'appli quand une version plus récente est publiée ici.
- **Journal** des 50 derniers événements (téléchargements, suppressions, lectures, erreurs), avec un appui long sur l'icône GT.

## Installation

1. Sur le téléphone Android (8.0 ou plus récent), ouvrir le lien **[Télécharger la dernière version](https://github.com/jbox0000-ux/grosses-tetes/releases/latest/download/GrossesTetes.apk)**.
2. Toucher **GrossesTetes.apk** puis **Installer**. La première fois, Android demande d'autoriser le navigateur à installer des applis, et Play Protect peut afficher « appli inconnue » : choisir **Installer quand même**.
3. Conseillé : *Paramètres → Applications → Grosses Têtes → Batterie → **Non restreinte***, pour que les téléchargements en arrière-plan ne soient pas coupés (notamment sur Samsung).

## Mises à jour

- Depuis la version 0.6 : toucher **Installer** dans le bandeau « Nouvelle version » de l'appli. La première fois, Android demande d'autoriser Grosses Têtes à installer des applis.
- Toujours possible aussi : rouvrir le lien de téléchargement ci-dessus.
- Chaque version s'installe **par-dessus** la précédente et garde tout : position de lecture, émission en cours, fichiers téléchargés.
- ⚠️ **Ne jamais désinstaller l'appli avant une mise à jour** : désinstaller efface les positions et les téléchargements.

## Confidentialité

- Aucun compte, aucune publicité, aucune statistique, aucune donnée envoyée à qui que ce soit.
- Les seules connexions sont celles au flux RSS public du podcast, aux fichiers audio, et à l'API publique de GitHub pour vérifier s'il existe une nouvelle version.
- Tout reste sur le téléphone : positions d'écoute, émissions téléchargées, journal.

## Fonctionnement technique

| Fichier | Rôle |
|---|---|
| `Feed.kt` | Lecture du flux RSS, **règle de tri** des intégrales, extraction des invités |
| `Store.kt` | Mémoire de l'appli : positions, émission en cours, cache glissant, retour, journal |
| `RefreshWorker.kt` | Mise à jour et téléchargements en arrière-plan (WorkManager) |
| `PlaybackService.kt` | Lecteur audio (Media3 / ExoPlayer), notification, minuteur, enchaînement |
| `MainActivity.kt` | Écran principal, menu des émissions, bandeaux, appuis longs |
| `Updater.kt` | Recherche et installation d'une nouvelle version |
| `App.kt` | Planification des tâches de fond |

- Langage : Kotlin. Android 8.0 minimum.
- Chaque envoi sur `main` qui change le code déclenche la compilation sur GitHub Actions (`.github/workflows/build-apk.yml`), puis la publication d'une *Release* avec l'APK. Les notes de la release sont tirées de [`CHANGELOG.md`](CHANGELOG.md). Une modification qui ne touche que la documentation ne publie pas de nouvelle version.
- Le nom d'une release (`vc6-b4`) porte le numéro de version (`versionCode`). C'est lui que le bouton « Nouvelle version » compare à la version installée.
- L'APK est signé avec une clé fixe (`app/debug.keystore`), pour que chaque version s'installe par-dessus la précédente.

### Compiler soi-même

1. Installer [Android Studio](https://developer.android.com/studio).
2. *File → Open…* sur ce dossier, puis attendre la synchronisation.
3. Brancher le téléphone en USB avec le débogage USB activé, puis cliquer sur ▶ *Run*.
   Sans câble : *Build → Build APK(s)*, puis copier `app-debug.apk` sur le téléphone.

Pour changer le nom de l'appli (et ce qu'il faut dire à « OK Google, ouvre … ») : `app/src/main/res/values/strings.xml`, ligne `app_name`.

## Statut

Projet personnel, développé avec l'aide de Claude (Anthropic). Pas de licence open source pour l'instant : le code est visible, mais tous droits réservés.
