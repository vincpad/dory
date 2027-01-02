# 0009 — Mise en production : Traefik, image GHCR, stack dans pablo_stacks

Date : 2026-12-19 · Phase 9 · Statut : adopté (remplace Cloudflare Tunnel, prévu par les specs)

## Choix

- **Exposition** : le serveur héberge déjà ses services derrière Traefik, avec un nom de domaine. Farouk y entre comme les autres, avec deux noms (l'app et ntfy) sur l'entrée publique. Plus de conteneur `cloudflared` ; `compose.prod.yml` est supprimé.
- **Image publiée** : `ghcr.io/vincpad/farouk`, construite par la CI à chaque tag `vX.Y.Z`. Le serveur ne construit plus rien : mettre à jour revient à changer une version et à tirer l'image (*Update* dans Dockge). La version qui tourne se lit dans le compose.
- **Stack hors de ce dépôt** : le compose de production vit dans le dépôt d'infrastructure (`pablo_stacks/farouk`), à côté des autres services, avec leurs conventions : `x-startup`, fichier d'environnement hors dépôt, réseau Traefik. Ce dépôt public garde seulement `docs/DEPLOY.md`, qui décrit le contrat de l'image : variables, dossiers, réglages ntfy, sauvegarde.
- **Données sur l'hôte** : des dossiers montés plutôt que des volumes Docker, avec des conteneurs en `1000:1000`. Le hook de backrest copie la base avec `sqlite3 .backup` avant chaque snapshot. `vapid.json` est sauvegardé comme un fichier ordinaire. Le `scripts/backup.sh` prévu par le plan devient inutile.

## Conséquences

- La première image publiée sur GHCR est privée : il faut la rendre publique une fois.
- Une migration de base n'est pas réversible : avant une mise à jour, garder un dump récent.
- L'image n'existe qu'en `linux/amd64` (le NAS). On peut ajouter `linux/arm64` dans le workflow si besoin.
