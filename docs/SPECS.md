# Specs app de tâches self-hosted

Version du 19 décembre 2026. Ce fichier fait référence pour le comportement fonctionnel ; `CLAUDE.md` et `docs/PLAN.md` décrivent comment le construire.

## Vue d’ensemble

Gestionnaire de tâches inspiré de Todoist, hébergé sur son propre serveur, avec une app Android native et une version web. Sa particularité : l’ajout de tâches en langage naturel, à la voix ou au clavier, analysé par un LLM.

Principes :

- **Self-hosted** : un serveur personnel (Docker), aucune donnée obligatoire chez un tiers.
- **Hors-ligne d’abord sur Android** : la base locale fait foi, la synchronisation suit.
- **LLM interchangeable** : Gemini, OpenAI ou un modèle local via Ollama, derrière une même interface.
- **Ajout rapide partout** : app, widget, raccourcis, tuile de réglages rapides.

## Fonctionnalités

Le MVP couvre les tâches, l’ajout en langage naturel, le widget, les rappels, la récurrence et les espaces pro/perso.

| Fonctionnalité | Portée | Android | Web |
| --- | --- | --- | --- |
| Tâches : titre, description, échéance, priorité (P1 à P4), labels | MVP | Oui | Oui |
| Projets regroupés par espace (Pro, Perso) | MVP | Oui | Oui |
| Ajout en langage naturel au clavier | MVP | Oui | Oui |
| Ajout vocal | MVP | Oui | Oui (Chrome) |
| Dictée continue de plusieurs tâches, affichées au fil de la parole | MVP | Oui | Oui (Chrome, Edge, Safari) |
| Aperçu modifiable avant enregistrement | MVP | Oui | Oui |
| Tâches récurrentes | MVP | Oui | Oui |
| Rappels avant l’échéance | MVP | Notifications locales | Web Push |
| Widget d’écran d’accueil | MVP | Oui | Non |
| Mode hors-ligne avec synchronisation | MVP | Oui | Non |
| Vues Aujourd’hui, À venir, En retard | MVP | Oui | Oui |
| Tri manuel et options de tri par vue | MVP | Oui | Oui |
| Notifications de partage (assignation, tâche terminée) | MVP | ntfy | Web Push |
| Heures calmes par espace | Plus tard | Oui | Oui |
| Raccourcis d’app et tuile de réglages rapides | Plus tard | Oui | Non |
| Sous-tâches (2 niveaux) | MVP | Oui | Oui |
| Historique des tâches terminées et statistiques | Plus tard | Oui | Oui |
| Commentaires et pièces jointes | Plus tard | Oui | Oui |

## Architecture

Un serveur PocketBase centralise les données ; l’app Android garde une copie locale complète, la version web travaille en ligne.

```
┌──────────────────────────────┐      ┌──────────────────────────────┐
│ App Android (Kotlin/Compose) │      │ Web (SvelteKit, PWA)         │
│ Room (fait foi hors-ligne)   │      │ Listes, vues, aperçu         │
│ Widget Glance, ajout rapide  │      │ Web Speech API               │
│ SpeechRecognizer, AlarmMgr   │      │ Service worker (Web Push)    │
└──────────────┬───────────────┘      └──────────────┬───────────────┘
     synchro + /parse                       API REST + /parse
┌──────────────┴─────────────────────────────────────┴───────────────┐
│ Serveur self-hosted (Docker sur NAS) : PocketBase (Go)             │
│ API REST, auth, SQLite, temps réel · /api/parse · planificateur    │
│ ntfy (push Android)  ·  cloudflared (Cloudflare Tunnel)            │
└──────────────────────────────────┬─────────────────────────────────┘
                          texte + contexte → JSON
                  ┌────────────────┴────────────────┐
                  │ LlmProvider : Gemini / Ollama…  │
                  └─────────────────────────────────┘
```

Les deux clients passent par `/parse` pour l’ajout en langage naturel ; seul le serveur parle au LLM et détient la clé API.

- **Backend** : PocketBase (binaire Go unique, SQLite, auth, API REST, temps réel) dans Docker, avec des hooks pour `/parse` et le planificateur. Alternative si besoin de plus de contrôle : FastAPI ou NestJS + Postgres.
- **Web** : SvelteKit en PWA installable.
- **Android** : Kotlin, Jetpack Compose, Room, WorkManager, Glance. Le natif est nécessaire pour le widget, les activités transparentes et les alarmes exactes.
- **Exposition** : nom de domaine en HTTPS derrière Cloudflare, idéalement via Cloudflare Tunnel pour n’ouvrir aucun port sur le réseau local.

## Ajout en langage naturel et vocal

La transcription se fait sur l’appareil ; le texte part ensuite vers l’endpoint `/parse` du backend, qui interroge le LLM et renvoie une tâche structurée, affichée pour validation.

1. **Transcription**
   - Android : `SpeechRecognizer` ou `RecognizerIntent`, avec `EXTRA_PREFER_OFFLINE` et la langue `fr-FR`.
   - Web : Web Speech API (Chrome uniquement ; l’audio passe par les serveurs de Google).
2. **Appel `POST /parse`** avec `{text, now, timezone}`. Le backend ajoute la liste des espaces, projets et labels de l’utilisateur au prompt.
3. **LLM** : sortie JSON contrainte par un schéma (`responseSchema` chez Gemini, structured outputs ailleurs). La clé API reste sur le serveur.
4. **Aperçu** : chips modifiables (date, heure, projet, priorité, récurrence), puis enregistrement.

Schéma de sortie attendu :

```json
{
  "title": "Appeler le plombier",
  "due_date": "2026-12-22",
  "due_time": "09:00",
  "priority": 2,
  "space": "perso",
  "project": "Maison",
  "labels": ["téléphone"],
  "recurrence": { "freq": "WEEKLY", "interval": null, "by_day": ["TU"], "nth": null,
                  "by_month_day": [], "by_set_pos": null, "by_month": [],
                  "count": null, "until": null, "mode": "fixed" },
  "reminders": [{ "offset_minutes": -15 }]
}
```

La récurrence est décrite par des champs (fréquence, intervalle, jours, rang, jours du mois…) et non par une chaîne RRULE : les valeurs énumérées et les entiers du schéma empêchent le modèle d'écrire une règle mal formée. Le serveur construit la RRULE à partir de ces champs, la valide, puis la renvoie aux clients dans le brouillon (`rrule`, `recurrence_mode`). Voir `docs/decisions/0003-langage-naturel.md`.

Pour une phrase qui énumère des éléments (« préparer la valise : passeport, chargeur, maillot »), le JSON contient en plus un tableau `subtasks` de titres, avec une échéance facultative pour chacun.

**Dictée continue** : un panneau « Je vous écoute… » garde la reconnaissance vocale active, en la relançant après chaque silence, jusqu'à la pause ou la validation. Chaque passage terminé part vers `/parse` avec `multiple: true` : le LLM y repère une ou plusieurs tâches (`{"tasks": [...]}`), en gardant ensemble une tâche, ses précisions et ses sous-tâches, et en ignorant les hésitations. Les tâches s'affichent en cartes au fur et à mesure ; chacune peut être retirée ou son titre corrigé, puis ✓ enregistre tout. Sans reconnaissance vocale (Firefox), le même panneau accepte la saisie au clavier. Si l'analyse d'un passage échoue, son texte brut est enregistré en `to_parse`.

**Fournisseur LLM** : une interface `LlmProvider` avec plusieurs implémentations (Gemini, OpenAI-compatible, Ollama). Sur l’offre gratuite de Gemini, Google peut utiliser les requêtes pour améliorer ses produits ; un modèle local via Ollama garde tout chez soi.

**Secours** : si le LLM ne répond pas, la tâche est enregistrée avec le texte brut comme titre et le statut `to_parse`. Un worker la fait analyser plus tard.

**Prompt** : quelques exemples en français couvrant les dates relatives (« mardi prochain », « dans 3 jours »), les récurrences et les priorités (« urgent » donne P1).

## Widget Android

Le widget, écrit avec Jetpack Glance, affiche les tâches aux échéances les plus proches et deux boutons d’ajout rapide : micro et texte.

**Contenu**

- 5 à 10 tâches non terminées, triées par échéance ; les tâches en retard en premier, en rouge.
- Une case à cocher par tâche pour la terminer sans ouvrir l’app (`actionRunCallback`).
- Un appui sur une tâche ouvre son détail dans l’app.
- Barre du bas : bouton micro et bouton texte.
- Filtre par espace choisi à l’ajout du widget (Pro, Perso ou Tous), via une activité de configuration.

**Ajout rapide**

Un widget ne peut ni enregistrer l’audio ni contenir de champ texte. Chaque bouton ouvre une activité transparente en style dialogue :

- **Micro** : lance la reconnaissance vocale dès l’ouverture, puis enchaîne sur le même parcours que le texte.
- **Texte** : champ de saisie avec clavier ouvert.
- **Ensuite** : appel à `/parse`, aperçu en chips modifiables, enregistrement dans Room, fermeture.

**Données et rafraîchissement**

- Lecture directe dans la base Room locale : le widget fonctionne hors-ligne.
- `TaskWidget().updateAll(context)` après chaque écriture dans Room.
- Un `WorkManager` périodique, plus un rafraîchissement à minuit, pour recalculer « aujourd’hui » et « en retard ».
- `SizeMode.Responsive` : en petit format, seulement les deux boutons et le nombre de tâches du jour.

## Rappels

Sur Android, les rappels sont des alarmes locales, donc fiables hors-ligne ; sur le web, ils passent par Web Push envoyé par le backend.

**Android**

- `AlarmManager.setExactAndAllowWhileIdle()` pour chaque rappel à venir.
- Reprogrammation après chaque synchronisation et sur `BOOT_COMPLETED`, `TIME_SET` et `TIMEZONE_CHANGED`.
- Permissions : `POST_NOTIFICATIONS` (Android 13+) et `SCHEDULE_EXACT_ALARM`, refusée par défaut depuis Android 14 : l’app renvoie vers l’écran de réglages pour l’activer.
- Actions dans la notification : Fait, +1 h, Demain.
- Un canal de notification par espace, pour que l’utilisateur règle le son de Pro et de Perso séparément.

**Web**

- Web Push (VAPID) via un service worker de la PWA.
- Un planificateur dans le backend envoie les notifications à l’heure prévue.
- Pas d’envoi Web Push vers un utilisateur dont l’appareil Android gère déjà le rappel, pour éviter les doublons.

**Règles**

- Un rappel est soit un décalage par rapport à l’échéance (−15 min, −1 h, −1 jour), soit une heure fixe.
- Un rappel par défaut, réglable dans les préférences, s’ajoute aux tâches qui ont une heure.
- Pour une tâche récurrente, les rappels suivent chaque nouvelle occurrence.

**Notifications de partage**

Le serveur prévient l’autre utilisateur quand une tâche d’un projet commun lui est assignée, quand elle est terminée et quand une tâche commune est ajoutée.

- Ces notifications partent du serveur, pas d’une alarme locale. Vers Android, elles passent par [ntfy](https://ntfy.sh) hébergé sur le NAS, via le protocole UnifiedPush : aucun service Google nécessaire.
- Vers le web : Web Push, comme les rappels.
- Chaque utilisateur peut couper chaque type de notification dans ses préférences ; les heures calmes s’appliquent aussi.

## Tâches récurrentes

Une tâche récurrente reste une seule tâche : à chaque complétion, son échéance avance à l’occurrence suivante et la complétion est inscrite dans l’historique.

**Stockage**

- Règle au format RRULE (iCal, RFC 5545), par exemple `FREQ=WEEKLY;BYDAY=MO`.
- Date de départ en heure locale + fuseau horaire (IANA, ex. `Europe/Paris`), jamais en UTC seul : sinon « tous les jours à 9 h » se décale au changement d’heure.

**Deux modes**

| Mode | Exemple | Prochaine échéance calculée depuis |
| --- | --- | --- |
| `fixed` | « tous les lundis » | le calendrier, quelle que soit la date de complétion |
| `after_completion` | « 3 jours après l’avoir fait » | la date de complétion |

**Complétion**

1. Calcul de l’occurrence suivante.
2. Mise à jour de `due_at` sur la même tâche ; reprogrammation des rappels.
3. Ajout d’une ligne dans `completions` avec la date de l’occurrence terminée.
4. Fin de la série si la RRULE a un `UNTIL` ou un `COUNT` atteint.

**Idempotence** : une complétion est identifiée par `(task_id, occurrence_date)`. Deux appareils qui terminent la même occurrence hors-ligne ne font pas sauter deux occurrences.

**Bibliothèques** : lib-recur en Kotlin (calcul hors-ligne), rrule.js côté web, dateutil côté Python ou équivalent côté backend. Les mêmes cas de test (passage à l’heure d’été, fin de mois, 29 février) tournent sur chaque implémentation.

**LLM** : il produit directement la RRULE (« un mardi sur deux » donne `FREQ=WEEKLY;INTERVAL=2;BYDAY=TU`) ; la règle est validée par la bibliothèque avant l’aperçu.

### Récurrence mensuelle

| Phrase dictée | RRULE |
| --- | --- |
| « tous les 15 du mois » | `FREQ=MONTHLY;BYMONTHDAY=15` |
| « le dernier jour du mois » | `FREQ=MONTHLY;BYMONTHDAY=-1` |
| « le 30 de chaque mois » | `FREQ=MONTHLY;BYMONTHDAY=28,29,30;BYSETPOS=-1` |
| « le premier lundi du mois » | `FREQ=MONTHLY;BYDAY=1MO` |
| « tous les 3 mois » | `FREQ=MONTHLY;INTERVAL=3` |

Exemple : échéance au 15 décembre, cochée le 17 décembre. En mode `fixed`, la prochaine échéance est le 15 janvier ; en mode `after_completion`, le 17 janvier.

- **Fin de mois** : `BYMONTHDAY=31` saute les mois sans 31 (comportement de la norme). Le prompt du LLM produit `BYMONTHDAY=-1` pour « le 31 » ou « le dernier jour », et la forme avec `BYSETPOS=-1` pour le 29 ou le 30, qui retombe sur le dernier jour des mois plus courts.
- **Retard** : par défaut, la prochaine échéance est la première occurrence future ; seule l’occurrence réellement faite entre dans `completions`. Avec l’option `catch_up` activée sur la tâche (factures, déclarations), les occurrences ratées sont présentées une par une.

## Sous-tâches

Une sous-tâche est une tâche avec un `parent_id`, limitée à 2 niveaux pour rester lisible sur mobile.

- **Héritage** : elle appartient au projet de sa tâche parente ; elle peut avoir sa propre échéance, sa priorité, ses rappels et un assigné différent.
- **Affichage** : la tâche parente montre une progression (« 2/5 ») et se déplie. Une sous-tâche avec une échéance apparaît aussi seule dans Aujourd’hui et À venir, avec le nom de sa parente en petit.
- **Widget** : seulement les tâches de premier niveau, avec leur progression ; une sous-tâche y figure seule si elle a sa propre échéance.
- **Complétion de la parente** : l’app propose de terminer aussi les sous-tâches restantes.
- **Parente récurrente** : à chaque nouvelle occurrence, ses sous-tâches sont décochées. Une parente récurrente sert ainsi de checklist (« Compta mensuelle : relevés, factures, déclaration »).
- **Création** : par le langage naturel (tableau `subtasks`), par un bouton « Ajouter une sous-tâche », ou en faisant glisser une tâche sous une autre.
- **Suppression de la parente** : ses sous-tâches sont supprimées avec elle, après confirmation.

## Tri

Chaque vue a un tri par défaut, et l’ordre manuel sert de dernier critère partout.

| Vue | Tri par défaut |
| --- | --- |
| Aujourd’hui | En retard d’abord, puis tâches avec heure (chronologique), puis sans heure (priorité P1 à P4, puis ordre manuel) |
| À venir | Groupé par jour, même tri qu’Aujourd’hui à l’intérieur de chaque jour |
| Projet | Ordre manuel (glisser-déposer) |
| Widget | Comme Aujourd’hui, complété par les prochaines tâches à venir |

- **Options par vue** : trier par échéance, priorité, date d’ajout ou ordre manuel ; regrouper par projet, espace, priorité, label ou assigné. Le choix est mémorisé par vue et par utilisateur.
- **Ordre manuel** : `position` est une clé de tri en texte (fractional indexing, comme LexoRank). Placer une tâche entre deux autres génère une clé intermédiaire : une seule ligne modifiée, donc pas de conflit de synchronisation quand vous réorganisez le même projet chacun de votre côté.
- **Sous-tâches** : triées entre elles par ordre manuel, sous leur parente.

## Espaces pro/perso

Pro et Perso sont des espaces, un niveau au-dessus des projets : Espace → Projet → Tâche.

- **Filtres** : l’app, la version web et chaque instance du widget peuvent afficher un espace ou tous.
- **Ajout en langage naturel** : le LLM déduit l’espace du projet cité ou du contexte (« appeler le client » va dans Pro). Sans indice, la tâche va dans la boîte de réception de l’espace par défaut.
- **Heures calmes par espace** : par exemple aucune notification Pro de 19 h à 8 h ni le week-end. Un rappel qui tombe pendant les heures calmes est décalé à leur fin.
- **Apparence** : une couleur par espace, reprise dans la liste, le widget et les notifications.
- **Extensible** : d’autres espaces (Asso, Famille) se créent sans changer le modèle.

## Modèle de données

Huit tables suffisent au MVP. Chaque table synchronisée porte `id` (UUID généré côté client), `updated_at` et `deleted_at` (suppression logique) pour la synchronisation.

| Table | Champs principaux |
| --- | --- |
| `spaces` | user\_id, name, color, quiet\_hours (JSON : plages par jour), position |
| `projects` | owner\_id, name, color, is\_inbox, position, archived |
| project\_members | project\_id, user\_id, space\_id (l’espace où ce membre range le projet), role (owner ou member), position |
| `tasks` | project\_id, assignee\_id (optionnel), parent\_id (optionnel), title, description, priority (1–4), due\_date, due\_time, timezone, rrule, recurrence\_mode (`fixed` ou `after_completion`), status (`open`, `done`, `to_parse`), raw\_input, position, completed\_at, catch\_up (booléen, défaut faux) |
| `labels` | name, color |
| `task_labels` | task\_id, label\_id |
| `reminders` | task\_id, user\_id, type (`offset` ou `absolute`), offset\_minutes, remind\_at |
| `completions` | task\_id, occurrence\_date, completed\_at, completed\_by, device\_id — unique sur (task\_id, occurrence\_date) |

Tables techniques côté serveur : `users`, `devices` (appareil, jeton Web Push, gère les rappels localement ou non) et `settings` (rappel par défaut, espace par défaut, fournisseur LLM).

**Synchronisation** : l’app envoie ses changements depuis le dernier `updated_at` connu et récupère ceux du serveur. En cas de conflit, la dernière écriture gagne, champ par champ.

**Partage entre deux utilisateurs** : le partage se fait au niveau du projet. Chaque membre range le projet commun dans l’un de ses propres espaces (`project_members.space_id`). Une tâche peut être assignée à l’un des deux ; les rappels sont propres à chaque utilisateur. Les règles d’accès PocketBase ne laissent voir une tâche qu’aux membres de son projet.

## Roadmap

Le développement suit six étapes ; chacune livre quelque chose d’utilisable.

1. **Backend** : PocketBase dans Docker, collections du modèle de données, authentification.
2. **Web CRUD** : listes, vues Aujourd’hui / À venir / En retard, espaces, projets, sous-tâches et tri.
3. **Langage naturel** : endpoint `/parse`, interface `LlmProvider`, prompt et tests sur une série de phrases en français ; aperçu côté web.
4. **Récurrence** : RRULE, complétion, table `completions`, cas de test partagés.
5. **Android** : Room, synchronisation, écrans principaux, ajout vocal, rappels locaux.
6. **Widget et finitions** : widget Glance, activités d’ajout rapide, Web Push, notifications de partage via ntfy, heures calmes, raccourcis et tuile.

## Décisions

Les choix de départ sont fixés ; la phase de test se fait avec un seul utilisateur.

| Sujet | Décision | Conséquence |
| --- | --- | --- |
| Utilisateurs | 2 comptes, projets partageables ; 1 seul pendant les tests | Tables `project_members`, `assignee_id`, rappels par utilisateur |
| Fournisseur LLM | Gemini, offre gratuite | Le texte des tâches dictées peut servir à Google ; l’interface `LlmProvider` permet de changer plus tard |
| Accès externe | HTTPS avec Cloudflare en protection | Vérifier que le temps réel de PocketBase (SSE) passe par le proxy ; si Cloudflare Access est activé, l’app doit utiliser un service token ou l’API doit en être exclue |
| Distribution Android | APK installé à la main | Mises à jour via [Obtainium](https://github.com/ImranR98/Obtainium), qui suit les releases d’un dépôt GitHub, GitLab ou Gitea ; APK signé avec une clé de release stable |
| Import Todoist | Non | Aucun |
| Hébergement | Docker sur le NAS | Un docker-compose avec PocketBase, ntfy et cloudflared (Cloudflare Tunnel) |
| Sauvegardes | Le restic existant | Ne pas sauvegarder la base SQLite pendant une écriture : une tâche planifiée produit d’abord un instantané cohérent (sauvegarde intégrée de PocketBase ou sqlite3 .backup) dans un dossier que restic sauvegarde |
| Notifications entre utilisateurs | Oui | ntfy auto-hébergé pour Android, Web Push pour le web (section Rappels) |
| Commentaires et pièces jointes | Plus tard | Rien à prévoir dans le MVP ; PocketBase gère déjà les fichiers le moment venu |

**Publication de l’APK** : une CI (GitHub Actions ou Gitea Actions) construit et signe l’APK à chaque tag, puis le publie en release. Obtainium détecte la nouvelle version et propose la mise à jour sur les deux téléphones. Hors Play Store, `SCHEDULE_EXACT_ALARM` ne pose aucune contrainte de publication.
