# 0004 — Récurrence : sémantique de la complétion

Date : 2026-12-19 · Phase 4 · Statut : adopté

Les specs (§ Tâches récurrentes) fixent les deux modes, le `catch_up`, l'idempotence et le comportement en fin de mois. Ce document fixe ce qu'elles laissent ouvert. Le comportement est figé par `shared/fixtures/recurrence.json` (45 cas), que rejouent Go (`server/recurrence`), TypeScript (`web/src/lib/occurrence.ts`) et, en phase 6, Kotlin (lib-recur).

## Dates calendaires « flottantes »

Les règles sont évaluées sur les dates locales de la tâche, traitées comme des dates UTC, sans fuseau. Une complétion ne change que `due_date` : `due_time` et `timezone` ne bougent pas. « Tous les jours à 9 h » reste donc à 9 h, heure locale, de part et d'autre d'un changement d'heure (cas `dst-*`). Les règles n'acceptent pas `BYHOUR` ni `BYMINUTE` : la récurrence porte sur des jours.

## Point de départ de la série

Il n'y a pas de champ « date de départ » : c'est l'échéance courante qui sert de `DTSTART`, ce qui évite de modifier le modèle de données. La cadence se conserve, puisque chaque échéance est une occurrence de la série (« un mardi sur deux » reste un mardi sur deux).

Conséquence pour `COUNT` : la règle stockée contient le nombre d'occurrences **restantes**. Chaque complétion le diminue du nombre d'occurrences consommées, la complétée et les sautées. À 0, la série est terminée.

## Mode `fixed`

La prochaine échéance est la première occurrence **après celle qui vient d'être complétée**. Faire une tâche en avance ne la fait donc pas sauter deux fois (cas `weekly-done-early`).

**Retard sans `catch_up`** : les occurrences passées sont sautées, et la prochaine échéance est la première occurrence **à partir d'aujourd'hui**. L'occurrence du jour est gardée si c'en est une, puisqu'elle reste à faire (cas `late-today-is-an-occurrence`). **Avec `catch_up`** : l'occurrence suivante, même si elle est déjà passée. Les retards se présentent alors un par un.

## Mode `after_completion`

Prochaine échéance = date de complétion + `INTERVAL` × `FREQ`. Les parties `BY…` sont ignorées : c'est l'exemple des specs (échéance au 15/12, cochée le 17/12, prochaine le 17/01). Les additions de mois sont ramenées au dernier jour du mois : le 31/01 + 1 mois donne le 28/02, et le 29/02 + 1 an donne le 28/02. `UNTIL` et `COUNT` s'appliquent aussi.

## Fin de série

Si `UNTIL` (inclus) est dépassé ou si `COUNT` est épuisé, la tâche passe à `done`. Sa règle reste stockée, pour l'historique.

## Première occurrence (création sans date)

Une tâche récurrente sans date reçoit comme échéance le premier jour qui correspond au motif, à partir d'aujourd'hui. L'intervalle est ignoré pour ce calcul : « un mardi sur deux » dit un samedi commence mardi prochain, alors que la norme ancrerait l'intervalle sur la semaine en cours. Ce calcul s'applique à `/api/parse` comme à toute écriture d'une tâche.

## Complétion côté serveur

`POST /api/tasks/{id}/complete` (`{occurrence_date?, device_id?}`, accès : membre du projet), en une seule transaction :

1. Si `(task_id, occurrence_date)` existe déjà, rien ne change (`duplicate: true`). C'est ce qui garantit l'idempotence : deux appareils qui complètent la même occurrence ne font pas sauter deux occurrences.
2. La ligne `completions` est créée, avec l'appareil et l'auteur.
3. Si l'occurrence n'est pas l'échéance courante (complétion hors-ligne d'une occurrence que la tâche a déjà dépassée), elle est seulement enregistrée.
4. Tâche non récurrente, ou fin de série : `status = done`.
5. Sinon : la nouvelle échéance et la règle (`COUNT`) sont enregistrées, les sous-tâches sont décochées, et les rappels à heure fixe sont décalés du même nombre de jours dans le fuseau de la tâche. Les rappels relatifs suivent l'échéance d'eux-mêmes.

Le web passe par cette route pour toute complétion. Rouvrir une tâche non récurrente reste une simple mise à jour de `status`.

## Validation

Toute écriture d'une tâche avec `rrule` passe par la grammaire stricte de `server/recurrence/syntax.go` : clés connues, chacune une seule fois, valeurs dans leurs bornes, `COUNT` et `UNTIL` exclusifs.
