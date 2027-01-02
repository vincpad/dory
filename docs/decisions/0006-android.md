# 0006 — Android : base, synchronisation, réseau local

Date : 2026-12-19 · Phase 6 · Statut : adopté

Code : `android/` (application `io.github.vincpad.farouk`). Commandes : `make android-test`, `make lint-android`, `make emulator`, `make android-it`.

## Versions

- **Cibles** : compileSdk 37.2 (les dernières librairies AndroidX exigent 37.1 ou plus), targetSdk 37 (dernière API stable ; la 38 n'existe qu'en bêta), minSdk 26.
- **Outils** : Gradle 9.9, Android Gradle Plugin 9.5, Compose (version de décembre 2026), Room 2.8, Hilt 2.61, WorkManager 2.12, Ktor 3.6, lib-recur 0.17.
- **Kotlin 2.4.21, pas 2.5** : Hilt 2.61 ne sait pas encore lire les métadonnées de Kotlin 2.5. À relever quand Hilt le supportera.
- **Hors Docker** : Gradle tourne sur la machine. L'émulateur et `adb` en ont besoin de toute façon, et le SDK y est installé. En CI, un job dédié utilise le SDK du runner Ubuntu.

## Logique partagée

`domain/FractionalIndex.kt` (portage du paquet npm `fractional-indexing`, CC0) et `domain/Recurrence.kt` (lib-recur) rejouent `shared/fixtures/fractional_index.json` et les 45 cas de `recurrence.json` : les résultats sont identiques à ceux du Go et du TypeScript. `domain/TaskViews.kt` reprend les règles de tri de `web/src/lib/views.ts`, avec les mêmes cas de test.

## Synchronisation (Room fait foi hors-ligne)

- **Écriture** : chaque modification est appliquée dans Room, puis ajoutée à une file d'attente (`pending_changes`), puis une synchronisation est demandée. Seuls les champs modifiés sont envoyés. Les modifications successives d'un même enregistrement sont regroupées, et une modification faite avant la création côté serveur est fusionnée dans cette création.
- **Envoi** : la file est rejouée dans l'ordre. Une erreur réseau ou serveur (5xx) arrête l'envoi, qui reprendra plus tard. Une requête que le serveur refuse (4xx : validation, droits) est abandonnée : la rejouer bloquerait toutes les suivantes, et la récupération rétablit la version du serveur. Une création déjà faite (réponse perdue avant un redémarrage) devient une mise à jour.
- **Récupération** : collection par collection, dans l'ordre parents puis enfants, tous les enregistrements dont `updated_at` est supérieur ou égal au curseur, suppressions logiques comprises. Un enregistrement qui a encore des modifications en attente n'est pas écrasé. Le serveur fusionne champ par champ, et la dernière écriture reçue gagne.
- **Complétion** : la prochaine occurrence est calculée localement (lib-recur), puis rejouée sur `POST /api/tasks/{id}/complete` avec l'occurrence et l'identifiant de l'appareil. Le serveur reste maître et idempotent. Aucune ligne `completions` n'est créée localement, ce qui évite les doublons au retour.
- **WorkManager** : synchronisation périodique toutes les 15 minutes, plus une synchronisation immédiate après chaque écriture et au démarrage, sous condition de réseau. Une file en attente part donc d'elle-même au retour du réseau.
- **Session** : au démarrage, la session est vérifiée par le serveur (`auth-refresh`). Si le serveur la refuse, l'appli se déconnecte ; une simple coupure réseau garde la session. Changer de compte vide la base locale.

## Android 17 : permission réseau local

Une appli qui cible l'API 37 ne peut plus joindre une adresse du réseau local (10/8, 172.16/12, 192.168/16, 169.254/16, 100.64/10, `*.local`…) sans la permission `android.permission.ACCESS_LOCAL_NETWORK`, demandée à l'utilisateur (groupe « appareils à proximité »). Sans elle, la connexion expire. Constaté sur l'émulateur : `10.0.2.2` est injoignable en ciblant 37, et joignable en ciblant 36.

L'appli déclare cette permission et ne la demande que si l'adresse du serveur est locale : en dev (émulateur), ou si l'appli pointe directement sur le NAS. Un serveur sur Internet (nom de domaine en HTTPS) n'en a pas besoin, et le système affiche son propre texte de demande. Les tests instrumentés l'accordent par `adb shell pm grant`. Source : developer.android.com/privacy-and-security/local-network-permission.

## Écrans (phase 6)

- **Écrans** : connexion (adresse du serveur et identifiants), Aujourd'hui, À venir, Toutes, Projets, puis vue d'un projet et détail d'une tâche (titre, description, date, heure, priorité, projet, sous-tâches, suppression).
- **Navigation et synchro** : filtre d'espace (Tous, Pro, Perso), tirer pour synchroniser, nombre de modifications en attente.
- **Ordre manuel** : par appui long, « Monter / Descendre ». Le glisser-déposer viendra plus tard.
- **Ajout rapide au clavier** : `/api/parse`, puis un aperçu à valider. Hors-ligne, la tâche est enregistrée en `to_parse`. La voix est prévue en phase 7.

## Tests

- **`make android-test`** : tests JVM (Robolectric, Room en mémoire, faux PocketBase sur le moteur de test de Ktor) couvrant la synchronisation, les cas partagés, le tri et la détection du réseau local.
- **`make android-it`** : test instrumenté sur l'émulateur, contre `make dev`, avec un compte jetable. Il crée une tâche par l'API, vérifie qu'elle apparaît, la termine avec le Wi-Fi et les données coupés (`svc`), rétablit le réseau, puis vérifie que le serveur a bien la tâche terminée et une seule complétion.
