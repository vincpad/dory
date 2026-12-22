# Plan de développement

Chaque phase livre quelque chose d'utilisable. Une case ne se coche qu'après avoir exécuté la vérification indiquée.
Pendant les phases 0 à 8, un seul utilisateur réel ; le deuxième compte n'existe que dans les tests et le seed.

---

## Phase 0 — Socle du dépôt

- [x] Monorepo selon l'arborescence de `CLAUDE.md`, `.gitignore`, `.env.example`
- [x] `server/` : PocketBase en framework Go qui démarre, sert `pb_public`
- [x] `compose.yml` (pocketbase, ntfy), `compose.dev.yml` (ports sur 127.0.0.1), `Dockerfile` multi-stage pour le serveur
- [x] `Makefile` avec toutes les cibles de `CLAUDE.md` (celles qui n'ont pas encore de contenu affichent « pas encore implémenté »)
- [x] CI : `make ci` (lint, tests, stack, smoke) en local ; le même enchaînement est dans `.github/workflows/ci.yml` (GitHub/Gitea Actions) pour chaque push, premier passage réussi sur GitHub Actions le 2026-12-19 (`vincpad/dory`, run #1 : lint-test et stack verts)

**Vérification** : `make dev` puis `curl -fsS http://127.0.0.1:8090/api/health` répond 200 ; `make test` passe ; `docker compose ps` montre les services sains. `make ci` passe en local.

## Phase 1 — Modèle de données et accès

- [x] Migrations Go pour `spaces`, `projects`, `project_members`, `tasks`, `labels`, `task_labels`, `reminders`, `completions`, `devices`, `settings` (champs de `docs/SPECS.md` § Modèle de données)
- [x] À l'inscription : création des espaces Pro et Perso, et d'un projet Boîte de réception dans chacun
- [x] API rules : espaces privés ; projets et tâches visibles par les membres du projet uniquement ; `completions` unique sur `(task_id, occurrence_date)`
- [x] `scripts/seed.sh` (ou commande Go) : 2 utilisateurs, un projet partagé, une dizaine de tâches variées (récurrentes, sous-tâches, en retard)
- [x] `scripts/smoke.sh` couvrant la création et la lecture

Écarts et précisions du modèle : `docs/decisions/0001-modele-de-donnees.md`.

**Vérification** : `make test-server` (un `ApiScenario` par règle, y compris les refus pour l'autre utilisateur) ; `make dev && make smoke`.

## Phase 2 — Web : CRUD, vues, tri, sous-tâches

- [x] Connexion, déconnexion
- [x] Vues Aujourd'hui, À venir, Projet ; filtre par espace
- [x] Création, édition, complétion, suppression ; sous-tâches sur 2 niveaux avec progression « 2/5 »
- [x] Tri par défaut de chaque vue (`docs/SPECS.md` § Tri) ; glisser-déposer avec fractional indexing ; options de tri mémorisées par vue
- [x] Build statique copié dans `pb_public` par le Dockerfile

Choix et limites de la phase : `docs/decisions/0002-web.md`.

**Vérification** : `make test-web` (Vitest sur le tri et le fractional indexing) ; `make e2e` (Playwright : créer, trier, compléter, sous-tâches) ; capture d'écran Playwright de la vue Aujourd'hui relue.

## Phase 3 — Ajout en langage naturel

- [x] `LlmProvider` + implémentations `fake` et `gemini` ; sélection par `LLM_PROVIDER`
- [x] `POST /api/parse` : entrée `{text, now, timezone}`, contexte utilisateur (espaces, projets, labels) ajouté au prompt, sortie validée (schéma de `docs/SPECS.md`, avec `subtasks`)
- [x] Repli `to_parse` + tâche planifiée qui réessaie
- [x] `shared/fixtures/parse_cases.json` : au moins 40 phrases françaises (dates relatives, heures, récurrences, priorités, espaces, sous-tâches, phrases ambiguës)
- [x] Web : champ d'ajout rapide, bouton micro (Web Speech API, `fr-FR`), aperçu en chips modifiables avant enregistrement
- [x] `make eval-parse` (manuel)

Décisions : `docs/decisions/0003-langage-naturel.md`. `make eval-parse` (2026-12-19, `gemini-3.5-flash-lite`, récurrence structurée) : 47/48 (97,9 %) ; après correction de la première occurrence, 14/14 sur les cas de récurrence. Après ajout des heures relatives et des « rappelle-moi de … » : 51/52 (98,1 %), seul échec un titre acceptable (« Préparer la réunion de lundi »), désormais admis par le cas.

**Vérification** : `make test-server` (validation, repli, provider fake) ; `make e2e` (ajout rapide avec provider fake) ; je lance moi-même `make eval-parse` et on vise ≥ 90 % de cas corrects avant de passer à la suite.

## Phase 4 — Récurrence

- [x] `shared/fixtures/recurrence.json` (au moins 25 cas : hebdo, mensuel le 15, le 31 → `BYMONTHDAY=-1`, le 30 → `BYSETPOS=-1`, premier lundi, tous les 3 mois, changement d'heure, retard avec et sans `catch_up`, `after_completion`, `UNTIL` et `COUNT`)
- [x] Complétion côté serveur : avance de l'échéance, ligne dans `completions`, sous-tâches décochées, rappels recalculés
- [x] Même logique en TS (aperçu web « prochaine occurrence ») couverte par les fixtures

Sémantique retenue : `docs/decisions/0004-recurrence.md` (45 cas partagés).

**Vérification** : `make test-server` et `make test-web` exécutent les mêmes fixtures ; `make smoke` complète une tâche mensuelle deux fois et vérifie les dates.

## Phase 5 — Rappels web et notifications de partage

- [x] Planificateur (cron PocketBase, chaque minute) : rappels dus → Web Push ; respecte les heures calmes plus tard
- [x] Inscription Web Push depuis la PWA (service worker, clés VAPID dans `.env`)
- [x] Notifications de partage (assignation, tâche commune ajoutée ou terminée) → Web Push et publication ntfy (sujet par utilisateur, jeton ntfy, accès refusé par défaut)
- [x] Pas de Web Push de rappel vers un utilisateur dont un appareil Android déclare gérer les rappels localement (`devices`)

Décisions : `docs/decisions/0005-notifications.md` (heures calmes reportées, clés VAPID générées si absentes).

**Vérification** : tests Go du planificateur avec horloge figée ; `make smoke` vérifie qu'un message arrive sur le sujet ntfy de l'autre utilisateur (`curl` sur l'API ntfy).

## Phase 6 — Android : base et synchronisation

- [x] Projet Gradle, Hilt, Room (mêmes entités que le serveur), écran de connexion (URL du serveur + identifiants)
- [x] Synchronisation : envoi des changements locaux, récupération depuis le dernier `updated_at`, conflits par dernière écriture ; WorkManager périodique + à la demande
- [x] Écrans Aujourd'hui, À venir, Projet, détail de tâche, sous-tâches, tri
- [x] Récurrence locale avec lib-recur, testée contre `shared/fixtures/recurrence.json`
- [x] Ajout rapide texte → `/api/parse` → aperçu ; hors-ligne : enregistrement `to_parse`

Décisions : `docs/decisions/0006-android.md` (Android 17 : permission `ACCESS_LOCAL_NETWORK` pour un serveur local ; Kotlin 2.4 tant que Hilt ne lit pas 2.5).

**Vérification** : `make android-test` (Room, sync avec serveur simulé, fixtures récurrence) ; `make android-it` sur émulateur contre `make dev` : se connecter, créer une tâche sur le web, la voir apparaître sur Android, la compléter hors-ligne (`adb shell svc wifi disable` et `svc data disable`), rétablir le réseau, vérifier côté serveur.

## Phase 7 — Android : voix, rappels, notifications

- [x] Ajout vocal (`SpeechRecognizer`, `EXTRA_PREFER_OFFLINE`, `fr-FR`) avec repli `debug_text` en debug
- [x] Rappels locaux `AlarmManager.setExactAndAllowWhileIdle`, reprogrammés après sync, au démarrage, au changement d'heure ou de fuseau ; parcours de demande de `POST_NOTIFICATIONS` et `SCHEDULE_EXACT_ALARM`
- [x] Actions de notification : Fait, +1 h, Demain ; un canal par espace
- [x] Réception ntfy via UnifiedPush pour les notifications de partage

**Vérification** : tests unitaires du calcul des alarmes (horloge figée) ; sur émulateur, `dumpsys alarm` montre l'alarme attendue après création d'une tâche à +2 min, puis la notification apparaît (capture d'écran).

## Phase 7 bis — Gestion des projets

Oubliée dans le découpage initial, alors que les specs la prévoient dans le MVP ; décisions : `docs/decisions/0008-gestion-des-projets.md`.

- [x] Web : créer (espace, couleur), modifier, archiver et restaurer, supprimer, quitter ; partager par e-mail, retirer un membre
- [x] Android : créer, modifier, changer d'espace, archiver et restaurer, supprimer, quitter (hors-ligne) ; partage depuis le web
- [x] Serveur : archivage et suppression réservés au propriétaire, suppression en cascade des tâches, invitation sans révéler l'existence des comptes

**Vérification** : `make test-server` (scénarios d'accès et d'invitation) ; `make e2e` (`projects.e2e.ts`) ; `make android-test` (`ProjectSyncTest`) ; sur émulateur, création puis archivage d'un projet vérifiés côté serveur.

## Phase 8 — Widget

- [x] Widget Glance : tâches non terminées triées comme la vue Aujourd'hui, case à cocher, boutons micro et texte, filtre d'espace choisi à l'ajout, `SizeMode.Responsive`
- [x] Activités transparentes d'ajout rapide (texte et voix) partagées avec l'app
- [x] Rafraîchissement après chaque écriture Room et à minuit

**Vérification** : tests `glance-appwidget-testing` ; sur émulateur, ajout du widget, capture d'écran, ajout via `debug_text`, la tâche apparaît dans le widget.

## Phase 9 — Mise en production

Choix : Traefik et le stack Dockge du NAS plutôt que Cloudflare Tunnel, sauvegarde par le backrest existant ([ADR 0009](decisions/0009-production.md)).

- [x] Image serveur publiée sur GHCR à chaque tag (`.github/workflows/image.yml` ; `v0.1.0` publiée le 2026-12-19)
- [x] Stack `dory/` dans `pablo_stacks` : image épinglée, données sur l'hôte, dump SQLite ajouté à `dump-databases.sh` ; déployé sur le serveur (`/api/health` OK, données transférées par `scripts/transfer.sh`)
- [x] `docs/DEPLOY.md` générique (image, variables, données, ntfy, mise à jour)
- [x] CI de release : à chaque tag, APK signé publié en release (compatible Obtainium) ; clé de signature dans les secrets de la CI. `v0.2.0` publiée : signature vérifiée (`apksigner`), version issue du tag, aucune adresse dans le code ; code R8 testé sur émulateur (`staging`)

**Vérification** : image tirée de GHCR et `make smoke` contre elle ; restauration du dump `data.db` sur une stack vierge ; installation de l'APK de release sur l'émulateur avec l'URL HTTPS.

## Phase 10 — Appareil e-ink (ESP32)

Conception : [docs/eink/DESIGN.md](eink/DESIGN.md) ; choix techniques : [ADR 0011](decisions/0011-appareil-eink.md). Carte : Waveshare ESP32-S3-ePaper-3.97, en portrait.

- [x] Serveur : collections `displays` et `display_pairings`, jumelage par code, jeton d'appareil, routes `/api/display/*`, `ParseAudio` (fake et Gemini), fractional indexing en Go
- [x] Web : Réglages → Écrans (associer par code, lister, révoquer)
- [x] `make dev-device` : stack de dev joignable depuis le réseau local
- [ ] Firmware (`firmware/`, ESP-IDF dans Docker, flash par `esptool` sur le Mac) : écran, boutons, menu d'apps, app Tâches, Wi-Fi et jumelage, veille — fait et vérifié sur la carte le 2026-12-22 sauf la veille sur batterie (non testée) et le Wi-Fi sans console (pas encore de portail)
- [ ] Dictée sur l'appareil : enregistrement, envoi, validation, file d'attente hors ligne — vérifié sur la carte avec `fake` ; reste la file d'attente hors ligne et un essai avec Gemini
- [ ] Cas audio d'évaluation (voix de synthèse `say`) et `make eval-parse` audio (manuel, après accord)

**Vérification** : `make test-server` (jumelage, refus pour un autre utilisateur et pour un jeton révoqué, dictée avec `fake`) ; `make e2e` (jumelage depuis le web) ; `make firmware` ; sur la carte, jumelage, liste du jour affichée, une tâche cochée et une tâche dictée visibles côté serveur.

---

## Plus tard (hors MVP)

Pistes d'amélioration repérées en cours de route (non planifiées) : `docs/AMELIORATIONS.md`.

Heures calmes par espace · raccourcis d'app et tuile de réglages rapides · historique et statistiques · commentaires et pièces jointes · provider Ollama · Web Push « tâche terminée » configurable finement.
