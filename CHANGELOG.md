# Notes de versions

Les numéros entre parenthèses sont les numéros internes (`versionCode`) comparés par le bouton « Nouvelle version ».

## 0.7

*21 décembre 2026 (8)*

- Le numéro de version s'affiche en bas de la liste et en haut du menu ☰.
- Un appui sur ce numéro vérifie tout de suite s'il existe une nouvelle version, et le dit clairement (nouvelle version, déjà à jour, ou vérification impossible).
- Heure de fin estimée sous la durée de l'émission en cours (« fini vers 16h42 »).
- Petit lecteur du téléphone (panneau Samsung, écran verrouillé, casque, voiture) : ⏮ recule de 30 s et ⏭ avance de 30 s.

## 0.6.1

*21 décembre 2026 (7)*

- Correction : le bandeau « ↩ Revenir à … » occupait tout le bas de l'écran et cachait la liste « Mes émissions ». Il a maintenant une hauteur fixe, sur une seule ligne.

## 0.6

*21 décembre 2026 (6)*

**Nouveautés**
- **Retour à l'endroit quitté** : après un changement d'émission ou un saut de plus de 5 minutes, un bandeau en bas propose « ↩ Revenir à … » pendant 10 minutes. Un appui court ramène à l'endroit quitté, un appui maintenu 5 s ferme le bandeau. Pendant ces 10 minutes, le cache de l'émission quittée (n-1 à n+3) est conservé : rien n'est retéléchargé en cas de retour.
- **Jamais de lecture en ligne** : une émission pas encore téléchargée l'est en priorité, en 4G/5G si besoin (celle-là seulement). Le bouton ▶ affiche un anneau avec le pourcentage, et la lecture démarre dès que le fichier est prêt.
- **Recul à la reprise** : 3 s après une pause courte, 15 s après plus d'une heure de pause.
- **Place libre** : en dessous de 1 Go, seules l'émission en cours et la suivante sont téléchargées, avec un message.
- **Journal** des 50 derniers événements, avec un appui long sur l'icône GT.
- **Notification, écran verrouillé et voiture** : petite icône GT, image GT, date et invités, boutons −30 s / +30 s à la place de « précédent / suivant ».
- **Bouton « Nouvelle version »** : l'appli signale une version plus récente publiée sur GitHub, la télécharge et lance l'installation.

**Améliorations**
- Une même émission n'est jamais téléchargée deux fois en même temps.
- L'enchaînement n'utilise que des fichiers téléchargés. Si la suivante n'est pas prête, elle est téléchargée en priorité.

## 0.5

*17 décembre 2026 (5)*

- Liste « Mes émissions » dans l'**ordre de diffusion** : l'émission en cours toujours en 2e ligne.
- **Séparation rouge entre deux semaines** (« Semaine du 14 décembre »).
- **Invités** de chaque émission, tirés du descriptif du flux : 3 lignes pour l'émission en cours, 2 lignes dans la liste, 1 ligne dans le menu.
- **Pourcentage écouté** en début de ligne : vert à 100 %, rouge en cours d'écoute, gris à 0 %.
- Durée et petite icône de fichier sur la première ligne. La ligne « Pas encore écoutée… » est supprimée.
- **Appui long de 5 s** sur une émission : marquée comme écoutée, ou de nouveau non écoutée.
- **Minuteur de sommeil** (icône lune) : 15, 30 ou 60 minutes, ou fin de l'émission.
- **Enchaînement** de l'émission suivante après 10 s, avec un bouton « Annuler », qui fonctionne aussi écran éteint.
- Suppression du bouton « Choisir l'émission en cours » (le menu ☰ reste), de l'onde sonore et de la ligne « position sauvée ».

## 0.4

*17 décembre 2026 (4)*

- Nouvel écran à l'identique de la maquette : **thème rouge**, grand bandeau lecteur, gros bouton ▶ blanc.
- **Icône GT** (lettres blanches sur fond rouge).
- **Menu « Choisir l'émission en cours »** : toutes les intégrales du flux, sans limite de date. Corrige le premier lancement, qui ne permettait pas de revenir à l'émission réellement en cours.

## 0.3

*17 décembre 2026 (3) – première version installable*

- Sauvegarde de la position **toutes les 7 secondes**.
- **Jamais de lecture automatique** à l'ouverture : l'émission en cours est prête, en pause.
- Écran allumé **5 minutes** quand l'appli est ouverte.
- **Pas d'historique avant n-1**.
- **Sauvetage des émissions en retard** : celles qui vont bientôt sortir du flux sont téléchargées et gardées.
- Clé de signature fixe : les versions suivantes s'installent par-dessus.

## 0.2

*16 décembre 2026 (2) – non publiée*

- **Cache glissant** : précédente, en cours et 3 suivantes sur le téléphone. La n-2 est supprimée au fur et à mesure.
- **Suivi de lecture résistant aux coupures** : position écrite immédiatement sur le téléphone, reprise après un plantage ou une fermeture forcée.

## 0.1

*29 novembre 2026 (1) – non publiée*

- Première version : tri des intégrales du lundi au vendredi, reprise de la lecture, téléchargement automatique en Wi-Fi, lecture en arrière-plan.
