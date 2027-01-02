# Farouk

Gestionnaire de tâches auto-hébergé, inspiré de Todoist : application web (PWA) et application Android native, avec ajout de tâches en langage naturel, au clavier ou à la voix, analysé par un LLM.

- Ajout rapide en français (« appeler le plombier mardi 9h urgent ») et dictée continue de plusieurs tâches.
- Espaces Pro / Perso, projets partagés entre deux comptes, sous-tâches, tri manuel.
- Tâches récurrentes (RRULE, fin de mois, mode « après l'avoir fait », rattrapage).
- Rappels par Web Push, notifications de partage via ntfy.
- Un seul conteneur applicatif (PocketBase + build web), plus ntfy ; en production derrière un reverse proxy (Traefik).

## Démarrer

Seul Docker est nécessaire (les outils Go et Node tournent dans des conteneurs).

```sh
cp .env.example .env      # puis renseigner GEMINI_API_KEY pour l'analyse réelle
make dev                  # http://127.0.0.1:8090
make seed                 # comptes de démo alice@ / bob@example.com, mot de passe password123
make ci                   # lint, tests, smoke, e2e
```

La stack de développement utilise un analyseur simulé (`fake`) ; `DEV_LLM_PROVIDER=gemini make dev` pour utiliser Gemini.

## App Android

APK de debug : `cd android && ./gradlew installDebug` (serveur de dev : `http://10.0.2.2:8090` depuis l'émulateur).

- **Ajout vocal** : bouton micro de l'écran d'accueil ou appui long sur l'icône (« Dicter des tâches »). Chaque phrase devient une carte, puis ✓ enregistre tout.
- **Rappels** : alarmes locales. Autorisez les notifications et les « alarmes et rappels » (bandeau dans l'app).
- **Notifications de partage** : installez l'appli [ntfy](https://ntfy.sh) et indiquez le ntfy du NAS (`NTFY_BASE_URL`) comme serveur par défaut dans ses réglages, puis rouvrez Farouk, qui s'y abonne seul ([ADR 0007](docs/decisions/0007-unifiedpush.md)).

## Déploiement

Image `ghcr.io/vincpad/farouk` publiée à chaque tag de version ; besoins (variables, données, ntfy, sauvegarde, mise à jour) : [docs/DEPLOY.md](docs/DEPLOY.md).

## Documentation

- `docs/SPECS.md` : spécifications fonctionnelles.
- `docs/PLAN.md` : plan de développement par phases et état d'avancement.
- `docs/decisions/` : décisions d'architecture (modèle de données, web, langage naturel, récurrence, notifications, Android, UnifiedPush, gestion des projets).
- `docs/AMELIORATIONS.md` : pistes d'amélioration repérées en cours de route.
- `CLAUDE.md` : conventions et commandes du dépôt.
