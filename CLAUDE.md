# CLAUDE.md — App de tâches self-hosted

Gestionnaire de tâches type Todoist, auto-hébergé, avec app Android native, version web,
et ajout de tâches en langage naturel (voix ou texte) analysé par un LLM.

- Specs fonctionnelles : `docs/SPECS.md` (référence pour le *quoi*). Lis la section concernée avant chaque phase.
- Plan de développement : `docs/PLAN.md` (le *dans quel ordre*, avec critères de fin vérifiables).
- En cas de contradiction entre ce fichier et les specs, demande avant de trancher.

## Façon de travailler

1. Au début d'une session : lis `docs/PLAN.md`, prends la première phase non terminée, annonce un plan court (5 à 10 lignes), puis implémente.
2. Une tâche n'est terminée que lorsque ses vérifications passent **en les exécutant** (tests, `docker compose`, `curl`, émulateur). Ne coche jamais une case de `docs/PLAN.md` sans avoir lancé la commande de vérification.
3. Petits commits, un par étape cohérente, messages en anglais au format Conventional Commits (`feat(server): add parse endpoint`).
4. Ne change pas la stack ni le modèle de données sans le signaler ; si une décision des specs pose problème, explique pourquoi et propose une alternative.
5. Si une vérification échoue deux fois pour une raison d'environnement (SDK absent, KVM indisponible…), arrête-toi et explique ce qui manque au lieu de contourner.

## Stack (décidée)

| Partie | Choix |
| --- | --- |
| Backend | PocketBase **utilisé comme framework Go** (`github.com/pocketbase/pocketbase`), routes et hooks en Go, migrations en Go |
| Base | SQLite (intégrée à PocketBase) |
| Web | SvelteKit + TypeScript, `adapter-static` en mode SPA, SDK JS PocketBase ; le build est servi par PocketBase depuis `pb_public` (un seul conteneur) |
| Android | Kotlin, Jetpack Compose, Room, WorkManager, Glance, Hilt, Ktor client ; minSdk 26, targetSdk = dernière API stable |
| Récurrence | RRULE (RFC 5545) : `teambition/rrule-go` (Go), `rrule` (npm), `org.dmfs:lib-recur` (Kotlin) |
| Push | Web Push (VAPID, `SherClockHolmes/webpush-go`) pour le web ; ntfy auto-hébergé + UnifiedPush pour Android |
| LLM | Interface `LlmProvider` ; implémentations `fake` (tests), `gemini` (défaut prod, offre gratuite), `ollama` (plus tard) |
| Prod | Image `ghcr.io/vincpad/farouk` (publiée à chaque tag) dans le stack Dockge du NAS, derrière Traefik ; stack versionné dans le dépôt d'infrastructure (`pablo_stacks`) ; voir `docs/DEPLOY.md` |

## Arborescence cible

```
.
├── CLAUDE.md
├── Makefile                 # point d'entrée de toutes les commandes
├── .env.example             # jamais de vrai secret commité ; .env est dans .gitignore
├── compose.yml              # services de base, AUCUN port publié
├── compose.dev.yml          # dev : publie les ports en local
├── server/                  # Go : main.go, migrations/, parse/, recurrence/, notify/, sync/
├── web/                     # SvelteKit
├── android/                 # projet Gradle
├── shared/fixtures/         # cas de test partagés par Go, TS et Kotlin
│   ├── recurrence.json      # règle + date de départ + complétion → occurrence attendue
│   └── parse_cases.json     # phrase FR + "now" figé → tâche attendue
├── scripts/                 # smoke.sh, backup.sh, emulator.sh…
└── docs/                    # SPECS.md, PLAN.md, decisions/ (ADR courts si besoin)
```

## Commandes (à créer en phase 0, puis à maintenir)

| Commande | Effet |
| --- | --- |
| `make dev` | `docker compose -f compose.yml -f compose.dev.yml up -d --build` |
| `make dev-device` | comme `make dev`, plus le port 8092 ouvert sur le réseau local (`compose.device.yml`) pour la carte e-ink ; à n'utiliser que sur le réseau domestique |
| `make down` | arrête la stack de dev |
| `make logs` | logs des conteneurs |
| `make seed` | `scripts/seed.sh` : données de dev idempotentes (alice@ et bob@example.com, mot de passe `password123`) dans la stack `make dev` |
| `make smoke` | `scripts/smoke.sh` : crée 2 utilisateurs de test, un projet partagé, des tâches, appelle `/api/parse` (provider `fake`) et vérifie les réponses avec `curl` + `jq` |
| `make web-dev` | serveur Vite (http://127.0.0.1:5173) avec rechargement à chaud, proxy vers la stack `make dev` |
| `make test` | tous les tests automatisés (server + web + android unitaires) |
| `make test-server` | `cd server && go test ./...` |
| `make test-web` | `cd web && npm run check && npm test` (Vitest) |
| `make e2e` | Playwright (image officielle, réseau de la stack) contre `make dev` ; captures dans `web/test-results/` |
| `make android-test` | `cd android && ./gradlew testDebugUnitTest` |
| `make emulator` | démarre l'émulateur de test sans fenêtre (`scripts/emulator.sh`) |
| `make emulator-gui` | émulateur avec fenêtre pour essayer l'app à la main : installe le build debug (compte de dev `alice@example.com` prérempli) contre `make dev` |
| `make android-it` | test instrumenté sur émulateur contre `make dev` (`scripts/android-it.sh` : compte jetable, `am instrument`) |
| `make eval-parse` | **manuel uniquement** : rejoue `parse_cases.json` contre Gemini réel (consomme du quota) et affiche le taux de réussite ; `ARGS="-only=<id ou tag>"` pour un sous-ensemble |
| `make lint` | `go vet`, `gofmt -l`, `eslint`/`prettier`, `ktlint` |
| `make ci` | contrôle complet en local : `lint`, `test`, `dev`, `smoke` (même enchaînement que la CI) |

La stack de dev utilise toujours le provider LLM `fake` (`compose.dev.yml`) ; `DEV_LLM_PROVIDER=gemini make dev` pour essayer Gemini à la main.

Ports de dev : PocketBase `8090` (API, admin `/_/`, web buildé), Vite `5173`, ntfy `8091`.

## Règles techniques

**Dates et heures**
- Une échéance = `due_date` + `due_time` facultatif + `timezone` IANA (défaut `Europe/Paris`). Jamais d'UTC seul pour une échéance récurrente.
- Toute logique dépendante de l'heure reçoit une horloge injectée (`Clock`). Les tests figent « maintenant » (référence : `2026-12-19T10:00:00` Europe/Paris) et couvrent les changements d'heure (29 mars et 25 octobre 2026).

**Récurrence**
- La même table `shared/fixtures/recurrence.json` est exécutée par les tests Go, TS et Kotlin : les trois implémentations doivent donner les mêmes résultats (fin de mois, `BYSETPOS=-1`, 29 février, mode `after_completion`, `catch_up`).
- Complétion idempotente : contrainte unique `(task_id, occurrence_date)` sur `completions`.

**LLM**
- La clé API ne quitte jamais le serveur. Les clients appellent `POST /api/parse` (authentifié).
- Les tests automatisés utilisent toujours `LLM_PROVIDER=fake` : aucun appel réseau vers Gemini en CI ou dans `make test`.
- Sortie contrainte par schéma JSON (`responseSchema`), puis validée côté serveur (RRULE parsable, projet existant, dates valides). En cas d'échec ou de quota dépassé : la tâche est créée avec le texte brut et `status = to_parse`.
- Modèle configurable par `GEMINI_MODEL` ; vérifie sur ai.google.dev quel modèle est disponible dans l'offre gratuite plutôt que de te fier à ta mémoire.
- Le prompt vit dans un fichier versionné (`server/parse/prompt.md`) avec des exemples en français ; toute modification du prompt s'accompagne d'un passage de `make eval-parse` (manuel, demande-moi avant).

**Accès et partage**
- Les règles d'accès PocketBase (API rules) sont la sécurité : un utilisateur ne voit que ses espaces et les projets dont il est membre (`project_members`). Chaque règle a un test `tests.ApiScenario` qui vérifie le refus pour l'autre utilisateur.

**Ordre manuel**
- `position` = clé de fractional indexing (chaîne). Même algorithme côté TS et Kotlin, couvert par des cas partagés.

**Sécurité**
- `compose.yml` ne publie aucun port ; seul `compose.dev.yml` le fait, et seulement sur `127.0.0.1`. Seule exception, voulue par l'utilisateur : `compose.device.yml` (`make dev-device`) ouvre le port 8092 sur le réseau local pour la carte e-ink ([ADR 0011](docs/decisions/0011-appareil-eink.md)).
- Secrets uniquement dans `.env` (non commité) ; maintiens `.env.example` à jour avec des valeurs factices.
- En debug Android, le trafic HTTP en clair n'est autorisé que vers `10.0.2.2` (émulateur) et `localhost`/`127.0.0.1` (téléphone réel via `adb reverse tcp:8090 tcp:8090`) ; la release n'accepte que HTTPS.

**Langue**
- Interface utilisateur en français (ressources `strings.xml`, fichiers i18n côté web). Code, identifiants, commentaires et commits en anglais.

## Android : émulateur et tests

- Depuis l'émulateur, le serveur de dev est joignable à `http://10.0.2.2:8090`.
- `scripts/emulator.sh` doit : vérifier `ANDROID_HOME`, créer si besoin l'AVD `todo_api` (image `google_apis` de la dernière API stable, en `arm64-v8a` sur Mac Apple Silicon, `x86_64` sur Linux ou Mac Intel : détecte avec `uname -m`), le lancer avec `-no-window -no-audio -no-snapshot`, puis attendre `adb wait-for-device` et `sys.boot_completed = 1`.
- Captures d'écran pour vérifier une UI : `adb exec-out screencap -p > /tmp/screen.png`, puis lis l'image.
- La reconnaissance vocale n'est pas fiable sur émulateur : l'activité d'ajout rapide accepte, en build debug uniquement, un extra `debug_text` qui remplace la transcription :
  `adb shell am start -n <package>/.quickadd.QuickAddActivity --es debug_text "appeler le plombier mardi 9h"`
- Alarmes : vérifie la programmation avec `adb shell dumpsys alarm | grep <package>` ; la logique de calcul des alarmes est testée en unitaire avec horloge figée.
- Widget : tests unitaires avec `androidx.glance:glance-appwidget-testing`, puis contrôle visuel sur l'émulateur.
- Si le SDK Android ou la virtualisation (KVM / Hypervisor) manquent, signale-le et continue sur les tests JVM.
- Android 17 (cible API 37) bloque le réseau local sans `ACCESS_LOCAL_NETWORK` : l'app la demande quand le serveur est local (`10.0.2.2`, IP privée) ; en test, `adb shell pm grant io.github.vincpad.farouk android.permission.ACCESS_LOCAL_NETWORK`.
- Code de release (R8) contre la stack de dev : `./gradlew assembleStaging` (paquet `io.github.vincpad.farouk.staging`, installable à côté du debug). L'APK de release ne contient aucune adresse de serveur.
- Gradle tourne sur l'hôte (SDK dans `/opt/homebrew/share/android-commandlinetools` si `ANDROID_HOME` n'est pas défini, JDK 21).
