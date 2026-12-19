# Améliorations potentielles

Des pistes repérées pendant le développement : elles ne sont ni planifiées ni promises. Chaque entrée dit d'où elle vient et ce qu'elle coûterait. Ce qui relève de la roadmap (heures calmes, statistiques, commentaires…) reste dans `docs/PLAN.md` § Plus tard.

## Analyse en langage naturel

### Calendrier des 14 prochains jours dans le prompt
- **Constat** : `eval-parse` du 2026-12-19, dictée « … et réserver le restaurant pour samedi ». Gemini a répondu jeudi 24/12 au lieu de samedi 26/12. Les jours de la semaine sont le point faible du modèle, et le serveur ne peut pas détecter l'erreur pour une tâche non récurrente.
- **Idée** : ajouter au contexte du prompt une table « sam. 19/12 = aujourd'hui, dim. 20/12 = demain, lun. 21/12, … » sur 14 jours, générée côté serveur avec l'horloge injectée. Le modèle lirait la date au lieu de la calculer.
- **Coût** : modification de `server/parse/prompt.md` et `prompt.go`, puis un passage de `make eval-parse` (environ 60 requêtes). Gain incertain : 1 erreur sur 59.

### Exemple du prompt trop proche d'un cas de test
- **Constat** : l'exemple « arroser les plantes 4 jours après l'avoir fait » du prompt ressemble presque mot pour mot au cas `after-completion-days`, ce qui flatte légèrement le score.
- **Idée** : le remplacer par une phrase sans rapport avec les cas de test.
- **Coût** : un passage de `make eval-parse`.

### Score de l'évaluation bruité
- **Constat** : à température 0, des cas changent de résultat d'un passage à l'autre sans aucune modification (3 cas entre deux passages le 2026-12-19).
- **Idée** : une option `eval-parse -repeat=3` qui rejoue chaque cas et affiche le taux de réussite par cas. Les cas instables deviennent visibles au lieu de faire varier le score global.
- **Coût** : 3 fois plus de quota par passage.

### Comparer avec un modèle plus capable
- **Idée** : lancer un passage avec `GEMINI_MODEL=gemini-3.6-flash`, gratuit lui aussi d'après la documentation du 2026-12-19, et comparer score, latence et fréquence des erreurs 503 avec `gemini-3.5-flash-lite`.
- **Coût** : un passage, sans changement de code.

### Gratuité du modèle de secours à confirmer
- **Constat** : la présence de `gemini-3.1-flash-lite` dans l'offre gratuite vient d'un résumé de la page de tarifs, pas d'une lecture mot à mot. Il a bien répondu à deux reprises pendant les évaluations.
- **Idée** : le vérifier dans le tableau de bord AI Studio (limites de débit par modèle), puis noter les limites RPM/RPD réelles dans `docs/decisions/0003-langage-naturel.md`.

## Dictée continue

- **Corrections à la voix** : « non, pas mardi, mercredi » ou « enlève la dernière » modifieraient les cartes déjà affichées, comme le fait Todoist. Il faudrait envoyer au LLM les cartes en cours avec le nouveau passage. Prompt et schéma plus complexes, cas d'évaluation dédiés.
- **Édition complète d'une carte** : aujourd'hui, seul le titre se modifie dans le panneau. Il faudrait ouvrir les chips de l'aperçu (date, projet, priorité…) au clic sur une carte.
- **Plusieurs tâches au clavier dans l'ajout rapide** : le mode multiple n'existe que dans le panneau vocal. L'ajout rapide pourrait proposer « 3 tâches détectées » quand le texte en contient plusieurs.

## Web

- **Glisser-déposer au doigt** : le glisser-déposer HTML5 ne marche pas au toucher. Une librairie de type pointer events, ou des boutons « monter / descendre » sur mobile, comblerait ce manque. Moins urgent tant que l'app Android couvre l'usage mobile.
- **Édition des labels** : le regroupement par label fonctionne, mais il n'y a pas encore d'écran pour créer, renommer ou supprimer un label.
- **Annuler une complétion récurrente** : cocher une tâche récurrente par erreur la fait avancer sans retour possible. Il faudrait un « Annuler » de quelques secondes qui supprime la ligne `completions` et restaure l'échéance (route serveur dédiée).
- **Faire glisser une tâche sous une autre** pour en faire une sous-tâche (prévu dans `docs/SPECS.md` § Sous-tâches, non fait en phase 2).

## Android

- **Glisser-déposer** pour l'ordre manuel et pour transformer une tâche en sous-tâche : aujourd'hui, seul l'appui long « Monter / Descendre » existe.
- **Récurrence lisible** : le détail d'une tâche affiche la RRULE brute ; porter `describeRRule` (web) en Kotlin, avec les mêmes cas de test, et permettre de modifier la règle.
- **Aperçu d'ajout rapide complet** : seules la priorité et le titre se modifient dans l'aperçu ; ajouter le choix de la date, de l'heure et du projet, comme sur le web.
- **Kotlin 2.5** : repasser à la dernière version dès qu'une version de Hilt lit ses métadonnées.
- **Retrait d'un partage** : un projet qu'un autre membre cesse de partager reste dans la base locale. Il faudrait une réconciliation périodique de la liste complète des identifiants visibles.
- **Partage depuis Android** : inviter et retirer des membres depuis l'app (route d'invitation appelée en direct, avec un message hors-ligne).
- **Assignations après un départ** : un membre qui quitte un projet reste assigné à ses tâches ; le serveur pourrait vider `assignee_id` à ce moment.

## Modèle de données

- **Date de départ explicite des séries** : aujourd'hui, l'échéance courante sert de point de départ et `COUNT` stocke les occurrences restantes (`docs/decisions/0004-recurrence.md`). Un champ `rrule_start` permettrait d'afficher « 3 sur 10 » et d'éditer une série sans perdre son point de départ. Il faudrait une migration et l'adaptation des trois implémentations.
