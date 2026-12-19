# 0001 — Modèle de données : précisions et écarts par rapport aux specs

Date : 2026-12-19 · Phase 1 · Statut : adopté

Le schéma est créé par `server/migrations/1766102400_init_schema.go`, les hooks métier sont dans `server/domain/`. Ce document liste ce qui précise ou s'écarte de `docs/SPECS.md` § Modèle de données.

## Identifiants

Toutes les tables synchronisées ont un `id` UUID (minuscules, 36 caractères) : le client peut le générer hors-ligne, sinon le serveur génère un UUID v4. La table `users` garde l'identifiant PocketBase (15 caractères), car elle n'est pas créée par les clients.

## Horodatage

`created_at` et `updated_at` sont des champs automatiques PocketBase (`autodate`) ; `deleted_at` sert à la suppression logique. La synchronisation (phase 6) s'appuiera sur `updated_at`.

## Dates locales

`due_date` et `completions.occurrence_date` sont du texte `YYYY-MM-DD`, et `due_time` du texte `HH:MM`. Ce sont des dates du calendrier et non des instants : avec le champ `timezone` (IANA, `Europe/Paris` par défaut), elles ne se décalent jamais au changement d'heure. Le serveur vérifie que la date existe (pas de 30 février) et qu'une heure est toujours accompagnée d'une date.

## Labels personnels

Les specs ne donnent pas de propriétaire à `labels`. Ajouts :

- `labels.user_id` : chaque utilisateur a ses propres labels ;
- `task_labels.user_id` : chacun étiquette les tâches pour lui-même, même dans un projet partagé.

L'autre membre ne voit donc ni les labels ni les étiquetages de son partenaire, ce qui suit le modèle de Todoist et évite de partager des noms de labels privés.

## Inscription fermée

`users.createRule = null` : seuls un superuser (interface d'admin `/_/`) ou la commande `seed` créent des comptes. Avec deux utilisateurs et un serveur exposé sur internet, une inscription publique n'apporte rien et ouvre une surface d'attaque. Les comptes créés reçoivent leurs données par défaut quel que soit le chemin de création.

## Données créées automatiquement

- **Nouvel utilisateur**, dans une seule transaction : espaces Pro (`a0`) et Perso (`a1`), une Boîte de réception par espace, avec sa ligne `project_members` (`owner`), et une ligne `settings` (espace par défaut Perso, rappel par défaut 15 min).
- **Nouveau projet** (hors boîte de réception) : ligne `project_members` du propriétaire, rangée dans son espace par défaut. Le client peut ensuite modifier `space_id` sur sa propre ligne.
- **Nouveau membre** sans `space_id` : rangé dans l'espace par défaut du membre. Un `space_id` qui n'appartient pas au membre est refusé.

## Règles métier vérifiées par le serveur

- Sous-tâches sur deux niveaux au plus, dans le projet de leur parente. Une tâche qui a des sous-tâches ne peut pas devenir sous-tâche. Déplacer une parente déplace ses sous-tâches.
- L'assigné doit être membre du projet.
- Valeurs par défaut : `priority = 4`, `status = open`, `timezone = Europe/Paris`, `recurrence_mode = fixed`.
- `completions` : unique sur `(task_id, occurrence_date)`, non modifiable ; `completed_by` doit être l'auteur de la requête ; `completed_at` vaut « maintenant » (horloge injectée) s'il est absent.
- Les boîtes de réception ne peuvent être ni créées par un client, ni supprimées, ni partagées.

## Réglages

`settings` contient en plus `default_reminder_enabled`, `view_prefs` (options de tri par vue, phase 2) et `notification_prefs` (phase 5). Un nombre PocketBase ne peut pas être nul, d'où le booléen séparé pour désactiver le rappel par défaut.

## Suppression d'un utilisateur

Les relations de propriété (`user_id`, `owner_id`, `project_id`, `task_id`) sont en suppression en cascade : supprimer un compte depuis l'admin supprime ses espaces, ses projets et leurs tâches. `assignee_id` et `completed_by` sont simplement vidés.
