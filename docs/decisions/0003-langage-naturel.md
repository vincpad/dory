# 0003 — Ajout en langage naturel

Date : 2026-12-19 · Phase 3 · Statut : adopté, en attente du passage de `make eval-parse`

## Modèle

`gemini-3.5-flash-lite` par défaut (`GEMINI_MODEL`). Vérifié le 2026-12-19 sur la documentation officielle : modèle stable, présent dans l'offre gratuite, sorties structurées prises en charge. Les limites de débit de l'offre gratuite ne sont pas publiées pour ce modèle : elles se consultent dans le tableau de bord AI Studio. Sur l'offre gratuite, Google peut utiliser les requêtes pour améliorer ses produits (déjà accepté dans `docs/SPECS.md` § Décisions).

## Récurrence structurée (écart avec le schéma initial des specs)

Avec une chaîne `rrule` libre, `gemini-3.5-flash-lite` produisait environ 1 récurrence sur 3 mal formée lors de `eval-parse` : son raisonnement écrit dans la chaîne (`BYDAY=1MO_OR_SIMILAR_…_WAIT_LET_ME_CHECK…`), `BYMONTHDAY=-1000`, `MODE=FIXED` glissé dans la règle. Le LLM remplit donc maintenant des champs typés (`freq`, `interval`, `by_day`, `nth`, `by_month_day`, `by_set_pos`, `by_month`, `count`, `until`, `mode`), dont les énumérations et les entiers sont imposés par le schéma de réponse. Le serveur construit la RRULE (`server/parse/recurrence.go`), applique sa grammaire stricte, puis `rrule-go`. Les clients reçoivent toujours une RRULE dans le brouillon : rien ne change pour le web ni pour Android. `docs/SPECS.md` est mis à jour.

## Pannes du modèle

L'offre gratuite renvoie souvent « high demand » (HTTP 503) : environ 1 appel sur 5 lors du premier `eval-parse`. Le provider réessaie une fois le même modèle après 1,5 s, puis passe au modèle de secours (`GEMINI_FALLBACK_MODEL`, `gemini-3.1-flash-lite` par défaut, `none` pour le désactiver). En cas de quota dépassé (429), il passe directement au modèle de secours, car les quotas gratuits sont comptés par modèle. Les autres erreurs 4xx (mauvaise configuration) ne déclenchent ni nouvelle tentative ni secours. Chaque appel est limité à 8 s, le tout à 25 s ; au-delà, le repli `to_parse` s'applique. La disponibilité gratuite de `gemini-3.1-flash-lite` vient d'un résumé de la page de tarifs, pas d'une lecture mot à mot : à vérifier si le secours échoue.

`rrule-go` accepte des règles mal formées (clés répétées, texte parasite collé à une valeur). Le serveur applique donc d'abord sa propre grammaire : clés connues, chacune une seule fois, valeurs dans leurs bornes, `COUNT` et `UNTIL` exclusifs.

## Qui crée la tâche

`POST /api/parse` ne crée rien : il renvoie un brouillon validé, que le client affiche et enregistre après relecture. En cas d'échec (`status: "to_parse"`), c'est aussi le client qui enregistre la tâche avec le texte brut. Le même parcours servira hors-ligne sur Android, où l'appel à `/api/parse` est impossible.

## Validation côté serveur

Le brouillon ne référence que des enregistrements de l'utilisateur. Un champ invalide est retiré avec un avertissement, sans faire échouer toute l'analyse :

- dates et heures valides ; une heure sans date vaut pour aujourd'hui ;
- projet : correspondance sans tenir compte de la casse ni des accents. Un projet cité l'emporte sur l'espace ; sinon on prend la boîte de réception de l'espace cité, ou à défaut celle de l'espace par défaut ;
- labels : seulement ceux qui existent ;
- RRULE : analysée avec `rrule-go`, sans `DTSTART`. S'il n'y a pas de date, l'échéance devient la première occurrence ;
- rappels : décalages entre −30 jours et 0. Le rappel par défaut des réglages s'ajoute aux tâches avec heure ;
- sous-tâches : 30 au maximum.

## Reprise des tâches `to_parse`

Une tâche cron (`PARSE_RETRY_SCHEDULE`, toutes les 5 minutes par défaut) traite au plus 10 tâches par passage, de la plus ancienne à la plus récente, et s'arrête au premier dépassement de quota. Le « maintenant » utilisé est la date de création de la tâche, pour que « demain » garde son sens. Le contexte est celui du propriétaire du projet.

## Tests sans réseau

- Le provider `fake` est déterministe : quelques règles de français, et les marqueurs `__fail__` / `__quota__` pour simuler les pannes.
- `compose.dev.yml` force `LLM_PROVIDER=fake`, même si `.env` contient `gemini`. Pour essayer Gemini en dev, lance `DEV_LLM_PROVIDER=gemini make dev`.
- `make smoke` échoue si le provider de la stack n'est pas `fake`.
- Le provider Gemini est testé contre un faux serveur HTTP (en-têtes, schéma de réponse, prompt, erreurs 429 et 5xx).

## Cas partagés

`shared/fixtures/parse_cases.json` : 52 phrases, avec « maintenant » figé au samedi 19 décembre 2026 à 10:00 (Paris). Elles couvrent les dates relatives, les heures, les récurrences (dont fin de mois et `after_completion`), les priorités, les espaces, les projets, les labels, les rappels, les sous-tâches et des phrases ambiguës. Seuls les champs présents dans `expected` sont comparés ; `title_any` et `rrule_any` acceptent des variantes. Un test Go vérifie que chaque cas est atteignable : une réponse parfaite, une fois validée, correspond à l'attendu.

`make eval-parse` rejoue ces phrases contre Gemini (4 s entre deux appels, option `ARGS="-only=recurrence"` pour un sous-ensemble) et affiche le taux de réussite par tag. Objectif : au moins 90 %. Toute modification de `server/parse/prompt.md` doit être suivie d'un nouveau passage.

## Dictée continue (plusieurs tâches)

Ajoutée à la demande, sur le modèle de l'ajout vocal de Todoist. `POST /api/parse` avec `"multiple": true` renvoie `{status, provider, items: [{draft, warnings}]}`. Le prompt n'ajoute sa section « Découpage » qu'en mode multiple : le mode une tâche reçoit le même prompt qu'avant. Le schéma de réponse est `{"tasks": [<schéma d'une tâche>]}`, avec au plus 20 tâches par passage. Le provider `fake` découpe sur la ponctuation et sur « puis », « ensuite », « et aussi », « ah et ».

Côté web, la reconnaissance tourne en continu (`continuous: true`) et redémarre après chaque `onend`, sauf en pause, si le micro est refusé ou après une erreur réseau, pour ne pas boucler. Chaque résultat final est analysé dès qu'il arrive. Les cartes gardent l'ordre de la dictée, même quand les analyses reviennent dans le désordre. Le bouton micro de l'ajout rapide ouvre ce panneau, qui remplace la dictée d'une seule tâche.

Les cas `multi_cases` de `parse_cases.json` (7 dictées) sont rejoués par `eval-parse` en mode multiple. Ils vérifient le nombre de tâches, puis chaque tâche dans l'ordre.

Premier passage (2026-12-19) : 57/59 (96,6 %), dictées 6/7. Les deux échecs sont des erreurs de date du modèle :
- « premier lundi du mois » daté d'un lundi qui n'est pas le premier. Le serveur remplace désormais une échéance hors de la série par la première occurrence.
- « samedi » rendu en jeudi dans une dictée de trois tâches. Aucune vérification serveur n'est possible pour une tâche non récurrente.

## Web

Champ d'ajout rapide sur toutes les vues, bouton micro (Web Speech API en `fr-FR`, visible seulement si le navigateur la propose), puis aperçu en chips modifiables : titre, date, heure, projet, priorité, récurrence (libellé en français, règle modifiable), labels, rappels et sous-tâches. Dans une vue Projet, un brouillon sans projet explicite va dans ce projet plutôt que dans la boîte de réception.
