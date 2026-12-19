# 0005 — Rappels et notifications de partage

Date : 2026-12-19 · Phase 5 · Statut : adopté (heures calmes : plus tard)

Code : `server/notify` (envoi, planificateur, hooks), `web/src/service-worker.ts`, `web/src/lib/push.ts` et le panneau « Réglages ».

## Canaux

| Notification | Web Push (navigateurs abonnés) | ntfy (sujet `todo-<id utilisateur>`) |
| --- | --- | --- |
| Rappel | oui, sauf si un appareil Android de l'utilisateur déclare `handles_reminders` | non : l'app Android sonne ses rappels localement (phase 7) |
| Assignation, tâche ajoutée ou terminée dans un projet partagé | oui | oui |

Chaque type peut être coupé dans les réglages (`settings.notification_prefs` : `reminders`, `assigned`, `shared_added`, `shared_completed` ; absent = activé). L'auteur d'un changement n'est jamais notifié. Les sous-tâches et les tâches `to_parse` ne sont pas annoncées, pour éviter qu'une dictée produise une rafale de messages. Une tâche créée déjà assignée ne produit que la notification d'assignation.

Les envois se font en arrière-plan : une panne d'un service de push ne ralentit ni ne fait échouer l'écriture d'une tâche. Un abonnement que le service de push déclare inconnu (404/410) est effacé de l'appareil.

## Planificateur

Une tâche cron, chaque minute, utilise l'horloge injectée.

- **Heure de déclenchement** : pour un rappel `absolute`, c'est `remind_at`. Pour un rappel `offset`, c'est `due_date` + `due_time` dans le fuseau de la tâche, plus le décalage. Une tâche datée sans heure compte pour 9 h. Le calcul dans le fuseau local garde « 15 min avant 9 h » à 8 h 45 pendant un changement d'heure.
- **Rattrapage** : un rappel dû depuis moins de 15 minutes part encore (redémarrage, cron en retard). Au-delà, il est abandonné plutôt qu'envoyé en retard.
- **Anti-doublon** : `notification_log`, une collection réservée au serveur (aucune règle d'accès), avec une clé unique par rappel et par occurrence (`reminder:<id>:<date>:<heure>`). Une tâche récurrente sonne donc à nouveau pour sa prochaine occurrence. Les entrées de plus de 30 jours sont purgées.
- **Heures calmes** : non traitées dans cette phase (prévu pour « plus tard »).

## Web Push

- **Clés VAPID** : `VAPID_PUBLIC_KEY` et `VAPID_PRIVATE_KEY` si elles sont fournies et valides (clé publique P-256 non compressée, clé privée de 32 octets, en base64url). Sinon, une paire est générée au premier démarrage et conservée dans `pb_data/vapid.json`, donc sauvegardée avec la base. C'est un écart avec le plan (« clés VAPID dans `.env` ») : ça évite une étape manuelle. Des valeurs factices copiées de l'ancien `.env.example` sont ignorées, avec un avertissement dans les logs. Changer de clés invaliderait tous les abonnements.
- **Abonnement** : le navigateur s'abonne depuis « Réglages ». L'abonnement est stocké dans un enregistrement `devices` (`platform: web`, `web_push`) dont l'identifiant est propre au navigateur et sert aussi pour les complétions.
- **Contexte sécurisé** : Web Push exige HTTPS ou `localhost`. Sur iPhone, l'app doit d'abord être ajoutée à l'écran d'accueil (PWA : manifeste et icônes). Les tests e2e partagent l'espace réseau du conteneur PocketBase pour l'atteindre via `http://localhost:8090`.

## ntfy

- **Accès** : refusé par défaut (`deny-all`). Les utilisateurs, droits et jetons sont déclarés par variables d'environnement (`NTFY_AUTH_USERS`, `NTFY_AUTH_ACCESS`, `NTFY_AUTH_TOKENS`) plutôt que créés par des commandes.
- **Compte du serveur** : l'utilisateur `todo-server` a lecture et écriture sur `todo-*`, avec un jeton (`NTFY_TOKEN` dans `.env` en production ; jeton de développement par défaut dans `compose.dev.yml`, la stack de dev n'écoutant que sur 127.0.0.1). Le hash de mot de passe déclaré correspond à un mot de passe aléatoire jeté : il n'a rien de secret, seul le jeton sert.
- **Comptes de lecture** : l'accès de chaque téléphone à son propre sujet (ou l'abonnement UnifiedPush) relève de la phase 7.
