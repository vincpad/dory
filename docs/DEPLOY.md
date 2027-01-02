# Déployer Farouk

Ce document décrit ce dont Farouk a besoin en production, indépendamment de l'infrastructure. Pour un exemple complet derrière Traefik, avec Dockge, voir le stack `farouk/` du dépôt d'infrastructure de l'auteur (privé). Le `compose.yml` de ce dépôt sert de référence pour le développement.

## Image

`ghcr.io/vincpad/farouk`, publiée par la CI (`.github/workflows/image.yml`) à chaque tag `vX.Y.Z` :

| Tag | Contenu |
| --- | --- |
| `1.2.3` | une version précise (à épingler en production) |
| `1.2` | la dernière version corrective de 1.2 |
| `latest` | la dernière version publiée |
| `main` | construction manuelle (*Run workflow*), pour tester avant une version |

L'image contient le serveur (PocketBase, API, tâches planifiées) et l'app web. Elle écoute sur le port `8090` et tourne avec un utilisateur non root. Avec `user: "UID:GID"`, le dossier de données doit appartenir à cet UID.

## Services

Deux conteneurs, à exposer chacun sur son propre nom de domaine en HTTPS :

| Service | Image | Port | Nom public |
| --- | --- | --- | --- |
| Farouk | `ghcr.io/vincpad/farouk` | 8090 | l'app, l'API et l'admin `/_/` |
| ntfy | `binwiederhier/ntfy:v2.38.4` | 80 | notifications Android (UnifiedPush) |

ntfy ne fonctionne pas sous un sous-chemin : il lui faut son propre nom. Farouk joint ntfy par le réseau interne (`NTFY_URL`). Les téléphones le joignent par son nom public (`NTFY_BASE_URL`).

## Données

| Conteneur | Chemin | Contenu | À sauvegarder |
| --- | --- | --- | --- |
| Farouk | `/pb/pb_data` | `data.db` (base de l'app, SQLite) | oui, avec une copie cohérente (`sqlite3 .backup`) |
| | | `auxiliary.db` (logs, SQLite) | facultatif |
| | | `vapid.json` (clés Web Push) | **oui** : les perdre désabonne tous les navigateurs |
| ntfy | `/var/lib/ntfy` | `user.db` (régénéré au démarrage), `cache.db` (messages en attente) | non |

Pour restaurer : arrêter Farouk, remettre `data.db` (même propriétaire), supprimer `data.db-wal` et `data.db-shm`, puis redémarrer.

## Variables d'environnement de Farouk

| Variable | Rôle |
| --- | --- |
| `PB_SUPERUSER_EMAIL`, `PB_SUPERUSER_PASSWORD` | superutilisateur créé au premier démarrage (admin `/_/`) |
| `LLM_PROVIDER` | `gemini` en production (`fake` : analyse simulée) |
| `GEMINI_API_KEY`, `GEMINI_MODEL`, `GEMINI_FALLBACK_MODEL` | analyse en langage naturel (voir `.env.example`) |
| `VAPID_SUBJECT` | `mailto:` d'une vraie adresse (Web Push) |
| `VAPID_PUBLIC_KEY`, `VAPID_PRIVATE_KEY` | facultatives : sans elles, les clés sont générées une fois dans `pb_data/vapid.json` |
| `NTFY_URL` | URL interne de ntfy, ex. `http://ntfy:80` |
| `NTFY_BASE_URL` | URL publique de ntfy, ex. `https://ntfy.example.com`. Le serveur n'accepte que les adresses de notification des téléphones qui commencent par cette URL. |
| `NTFY_TOKEN` | jeton du serveur auprès de ntfy (`ntfy token generate`) |
| `TZ` | `Europe/Paris` |

## Configuration de ntfy

Ces réglages sont obligatoires ; voir `compose.yml` pour les valeurs exactes.

- `NTFY_BASE_URL` : la même URL publique.
- `NTFY_AUTH_DEFAULT_ACCESS=deny-all`, `NTFY_BEHIND_PROXY=true`.
- Utilisateur `todo-server` avec le jeton `NTFY_TOKEN` (`NTFY_AUTH_USERS`, `NTFY_AUTH_TOKENS`).
- `NTFY_AUTH_ACCESS=todo-server:todo-*:rw,everyone:up*:rw`. Les téléphones lisent leur sujet `up…` aléatoire, et les messages sont chiffrés de bout en bout ([ADR 0007](decisions/0007-unifiedpush.md)).

## Après le premier démarrage

1. **Admin** `https://<app>/_/` : *Settings → Application → Trusted proxy* : en-tête `X-Forwarded-For`, option *Use rightmost IP* (l'adresse ajoutée par le reverse proxy). Sinon, les logs et la limitation de débit voient l'IP du proxy.
2. **Comptes** : *Collections → users → New record*. L'inscription publique est fermée. Ne pas lancer `make seed`, qui crée des comptes de démo.
3. **Téléphone** : dans Farouk, serveur `https://<app>` ; dans l'appli ntfy, serveur par défaut `https://<ntfy>`, puis rouvrir Farouk.

## Mise à jour

1. Créer un tag de version dans ce dépôt (`git tag v1.2.3 && git push origin v1.2.3`) : la CI publie l'image.
2. Changer la version épinglée dans le compose du serveur, puis télécharger l'image et recréer le conteneur (*Update* dans Dockge).

Les migrations de base s'appliquent au démarrage. Faire une sauvegarde avant : revenir à une version précédente après une migration demande de restaurer `data.db`.

La première image publiée sur GHCR est privée. Il faut la rendre publique une fois (GitHub → *Packages* → `farouk` → *Package settings* → *Change visibility*), ou connecter le serveur à GHCR avec un jeton.

## App Android

Chaque tag `vX.Y.Z` publie aussi un APK signé dans une release GitHub (`.github/workflows/release.yml`) ; [Obtainium](https://github.com/ImranR98/Obtainium) la suit et propose les mises à jour. Le `versionCode` vient du tag (`1.2.3` → `10203`). L'APK ne contient aucune adresse de serveur : l'écran de connexion propose `https://`, à compléter une fois.

**Clé de signature**, une seule fois :

1. `scripts/release-key.sh` crée la clé dans `~/.dory-release/` et affiche son mot de passe.
2. Garder le fichier `.jks` et le mot de passe dans un gestionnaire de mots de passe. Une autre clé ne peut pas mettre à jour l'app installée : il faudrait la désinstaller sur chaque téléphone.
3. Dans GitHub (*Settings → Secrets and variables → Actions*), créer `DORY_KEYSTORE_BASE64`, `DORY_KEYSTORE_PASSWORD`, `DORY_KEY_PASSWORD` et `DORY_KEY_ALIAS` (noms gardés de l'ancien nom du projet), avec les valeurs affichées par le script.

**Sur le téléphone** :

1. Si une version de développement est installée (`./gradlew installDebug`), la désinstaller : sa signature diffère. Les données reviennent du serveur à la connexion.
2. Obtainium → *Ajouter une app* → `https://github.com/vincpad/farouk`.
3. Installer, ouvrir, puis saisir l'adresse du serveur et ses identifiants.

**Vérifier le code minifié avant un tag** : `./gradlew assembleStaging` produit le code de la release (R8), signé avec la clé de debug, installable à côté de l'app de debug (`io.github.vincpad.farouk.staging`) et pointé sur la stack de dev. La CI le construit à chaque push.
