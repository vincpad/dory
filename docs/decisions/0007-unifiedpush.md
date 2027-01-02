# 0007 — Notifications de partage sur Android (UnifiedPush)

Date : 2026-12-19 · Phase 7 · Statut : adopté

Code : `android/.../push/FaroukPushService.kt`, `server/notify` (`dispatcher.go`, `ValidEndpoint`), ACL ntfy dans `compose.yml`.

## Choix

Le téléphone reçoit les notifications de partage (assignation, tâche ajoutée ou terminée dans un projet partagé) via [UnifiedPush](https://unifiedpush.org), avec le ntfy auto-hébergé comme distributeur. Aucun service Google n'est nécessaire. Les rappels restent des alarmes locales ([0005](0005-notifications.md)).

- **Côté téléphone** : l'appli ntfy (F-Droid ou Play Store) est configurée avec l'adresse du ntfy du NAS comme serveur par défaut. Farouk s'enregistre au démarrage (connector `org.unifiedpush.android:connector` 3.3.6) et reçoit un endpoint `https://ntfy.<domaine>/up<12 caractères>` ainsi qu'une paire de clés Web Push générée sur l'appareil.
- **Stockage** : l'endpoint et les clés vont dans le champ `devices.web_push` existant, sous la même forme qu'un abonnement de navigateur (`{endpoint, keys: {p256dh, auth}}`). Le modèle de données ne change pas.
- **Envoi** : le serveur envoie au téléphone le même message Web Push chiffré (RFC 8291, aes128gcm, VAPID) qu'aux navigateurs. Seul le téléphone peut le déchiffrer. ntfy le relaie tel quel en base64 et le connector le déchiffre. Un appareil Android ne reçoit jamais les rappels par ce canal.
- **Trajet interne** : un endpoint qui commence par `NTFY_BASE_URL` est livré par l'URL interne (`http://ntfy:80`), pour ne pas sortir puis revenir par le reverse proxy.
- **Le sujet `todo-<id>`** (publication en clair avec jeton serveur) reste publié ; il sert au débogage et à qui voudrait s'y abonner à la main avec un jeton.

## Sécurité

- **ACL ntfy** : `everyone:up*:rw`. L'appli ntfy du téléphone s'abonne de façon anonyme à son sujet aléatoire (12 caractères alphanumériques, environ 70 bits : il faudrait le deviner). Les messages sont chiffrés de bout en bout : les lire n'apprend rien. Écrire dans le sujet de quelqu'un demande aussi de le connaître ; c'est la configuration recommandée par ntfy pour UnifiedPush avec `deny-all`. Les sujets `todo-*` restent fermés.
- **Endpoints contrôlés** : l'endpoint est fourni par le client, donc le serveur le valide à chaque enregistrement d'un appareil (`OnRecordValidate`). Il doit être en HTTPS, sans identifiants dans l'URL, ou commencer par `NTFY_BASE_URL` (ntfy joignable en HTTP sur le réseau local). Sans cette règle, un utilisateur pourrait faire envoyer des requêtes POST par le serveur vers des services internes (SSRF).
- **Déconnexion** : Farouk se désinscrit du distributeur, et le compte suivant ne reçoit donc pas les notifications du précédent.

## Appareils inactifs

Un téléphone ne prend la main sur les rappels web que s'il s'est manifesté depuis moins de 7 jours (`last_seen_at`, mis à jour à chaque ouverture de l'app). Un téléphone perdu ou désinstallé ne prive donc pas durablement les navigateurs de leurs rappels.

## Vérification

- Tests Go : livraison au téléphone des seules notifications de partage, route interne vers ntfy, validation des endpoints, appareil inactif.
- `make smoke` : vrai conteneur ntfy, endpoint `up…` enregistré par l'API, message chiffré reçu sur le sujet, endpoint interne refusé.
- Sur un téléphone réel : installer ntfy, choisir le serveur du NAS, ouvrir Farouk, puis assigner une tâche depuis un autre compte. Ce dernier maillon n'est pas testable sur l'émulateur de CI (pas d'appli ntfy).
