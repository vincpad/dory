# Dory

Gestionnaire de tâches auto-hébergé, inspiré de Todoist : application web (PWA) et application Android native, avec ajout de tâches en langage naturel, au clavier ou à la voix, analysé par un LLM.

- Ajout rapide en français (« appeler le plombier mardi 9h urgent ») et dictée continue de plusieurs tâches.
- Espaces Pro / Perso, projets partagés entre deux comptes, sous-tâches, tri manuel.
- Tâches récurrentes (RRULE, fin de mois, mode « après l'avoir fait », rattrapage).
- Rappels par Web Push, notifications de partage via ntfy.
- Un seul conteneur applicatif (PocketBase + build web), plus ntfy ; exposition prévue via Cloudflare Tunnel.

## Démarrer

Seul Docker est nécessaire (les outils Go et Node tournent dans des conteneurs).

```sh
cp .env.example .env      # puis renseigner GEMINI_API_KEY pour l'analyse réelle
make dev                  # http://127.0.0.1:8090
make seed                 # comptes de démo alice@ / bob@example.com, mot de passe password123
make ci                   # lint, tests, smoke, e2e
```

La stack de développement utilise un analyseur simulé (`fake`) ; `DEV_LLM_PROVIDER=gemini make dev` pour utiliser Gemini.

## Documentation

- `docs/SPECS.md` : spécifications fonctionnelles.
- `docs/PLAN.md` : plan de développement par phases et état d'avancement.
- `docs/decisions/` : décisions d'architecture (modèle de données, web, langage naturel, récurrence, notifications).
- `docs/AMELIORATIONS.md` : pistes d'amélioration repérées en cours de route.
- `CLAUDE.md` : conventions et commandes du dépôt.
