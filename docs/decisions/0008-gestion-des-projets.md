# 0008 — Gestion des projets

Date : 2026-12-19 · Après la phase 7 (oubli du découpage initial) · Statut : adopté

Code : `server/domain/projects.go`, migration `1766275200_project_owner_rules.go`, `web/src/lib/components/{Sidebar,ProjectDialog,ShareDialog}.svelte`, `android/.../data/repo/ProjectRepository.kt`, `android/.../ui/ProjectDialogs.kt`.

## Droits

| Action | Qui | Comment |
| --- | --- | --- |
| Créer | tout utilisateur | `POST /api/collections/projects/records` avec un champ en plus, `space_id` : l'espace où le créateur range le projet. Sans ce champ, c'est son espace par défaut. |
| Renommer, changer la couleur | tout membre | Le nom est commun à tous les membres. |
| Ranger dans un autre espace | chaque membre pour lui-même | Mise à jour de sa ligne `project_members.space_id`. |
| Archiver, restaurer | propriétaire | Règle d'accès : `archived` et `deleted_at` ne changent que si l'auteur est le propriétaire. Une boîte de réception ne s'archive jamais. |
| Supprimer | propriétaire | Suppression logique (`deleted_at`). Un hook supprime de la même façon les tâches du projet, dans la même transaction, pour que la synchronisation de chaque appareil les voie partir. |
| Inviter | propriétaire | `POST /api/projects/{id}/members` avec `{email}`. Le serveur cherche le compte. L'adresse inconnue, la sienne et celle d'un membre existant reçoivent la même réponse, « Impossible d'inviter cette adresse. », pour ne pas révéler qui a un compte. L'invité range le projet dans son espace par défaut et reçoit une notification de partage. |
| Retirer un membre, quitter | propriétaire, ou le membre lui-même | Suppression réelle de la ligne `project_members` : les règles d'accès (`memberOf`) ne tiennent pas compte de `deleted_at`. Une suppression logique laisserait donc l'accès ouvert. |

## Vues

Un projet archivé disparaît de la barre latérale et de l'onglet Projets, et ses tâches quittent Aujourd'hui, À venir et Toutes. Il reste consultable depuis la section « Archivés », où son propriétaire peut le restaurer.

## Android

La gestion passe par la même file d'attente hors-ligne que les tâches. À la création, une ligne de propriétaire provisoire affiche tout de suite le projet dans le bon espace. La ligne créée par le serveur (autre identifiant) la remplace au pull suivant. Changer d'espace avant le premier envoi modifie la création en attente. Quitter un projet ajoute une opération `delete` à la file d'attente et efface localement le projet et ses tâches.

Le partage (invitation, retrait de membre) se fait depuis le web : il demande le serveur en direct pour chercher un compte par e-mail.

## Vérification

- Go : `TestProjectManagement`, `TestInvitation` (cas refusés compris).
- Playwright : `web/e2e/projects.e2e.ts` (créer, renommer, refus d'une adresse inconnue, invitation, archivage et restauration, suppression vue par l'autre membre).
- Kotlin : `ProjectSyncTest` (création hors-ligne et remplacement de la ligne provisoire, suppression, départ), `TaskViewsTest` (projet archivé).
- Émulateur : création dans Perso avec une couleur, puis archivage (vérifiés côté serveur).
