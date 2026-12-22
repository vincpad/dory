# 0010 — Photos des tâches

Date : 2026-12-22 · Statut : adopté (pièces jointes avancées depuis « plus tard », à la demande de l'utilisateur)

## Choix

- **Champ `tasks.photos`** : un champ fichier PocketBase, jusqu'à 20 images (JPEG, PNG, WebP, HEIC) de 15 Mo au plus chacune, avec une vignette 240×240. Les fichiers vont dans `pb_data/storage`, sur l'hôte. La sauvegarde existante les couvre : seules les bases brutes `*.db*` en sont exclues.
- **Fichiers protégés** : une photo se lit avec un jeton de fichier de courte durée (`/api/files/token`), émis à un utilisateur qui voit la tâche. Les règles d'accès des tâches s'appliquent donc aux photos. Testé : sans jeton ou avec le jeton d'un autre utilisateur, la réponse est 404.
- **Ajout et retrait** sans réécrire la liste : `photos+` (envoi multipart) et `photos-` (nom du fichier).
- **Android** :
  - prise de vue (`TakePicture`) ou choix d'une image (`PickVisualMedia`), sans permission caméra ;
  - l'image est réduite à 2048 px au plus et pivotée selon l'EXIF, puis mise dans la file d'attente hors ligne (opération `photo_add`, fichier dans l'espace privé de l'app) ;
  - elle est envoyée à la synchronisation, et affichée depuis le fichier local tant qu'elle est en attente.
- **Web** : vignettes, ouverture en grand, ajout (l'appareil photo s'ouvre sur mobile) et retrait depuis l'éditeur. Les lignes de tâche indiquent « 📷 n ».

## Limites

- Une tâche supprimée (suppression logique) garde ses fichiers sur le serveur jusqu'à sa suppression réelle.
- Pas de commentaires : les photos sont attachées à la tâche, pas à une note séparée.
