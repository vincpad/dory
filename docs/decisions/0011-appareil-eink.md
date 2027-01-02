# 0011 — Appareil e-ink (ESP32) : jumelage, routes, dictée audio

Date : 2026-12-22 · Statut : adopté. Conception de l'interface : [docs/eink/DESIGN.md](../eink/DESIGN.md).

## Choix

- **Collection `displays`**, distincte de `devices` (abonnements de notifications) :
  - champs : utilisateur, nom, empreinte SHA-256 du jeton, dernière connexion ;
  - le jeton lui-même n'est jamais stocké ;
  - l'utilisateur voit ses écrans et peut les supprimer, ce qui révoque le jeton ;
  - il ne peut ni en créer ni en modifier par l'API générique : seul le jumelage en crée.
- **Jumelage par code**, sans mot de passe sur l'appareil, en trois étapes :
  1. L'appareil appelle `POST /api/display/pair` et reçoit un code de 6 caractères (sans 0/O ni 1/I) et un secret. Le code vit 10 minutes.
  2. L'utilisateur saisit le code dans le web (`POST /api/displays/claim`). Le serveur crée l'écran et un jeton aléatoire de 32 octets.
  3. L'appareil interroge `POST /api/display/pair/poll` avec son secret et reçoit le jeton une seule fois. La demande de jumelage est alors supprimée.
  - Les demandes de jumelage sont dans la collection `display_pairings`, sans aucune règle d'API.
- **Authentification** : en-tête `Authorization: Display <jeton>`.
  - Le serveur retrouve l'écran par l'empreinte du jeton.
  - Il agit au nom de l'utilisateur (`e.Auth`), donc les règles d'accès des tâches s'appliquent telles quelles.
  - Le jeton ne sert que pour les routes `/api/display/*`.
- **Routes de l'appareil**
  - `GET /api/display/today` : tâches en retard, du jour et des 7 prochains jours, avec les noms de projets, les espaces et un ETag.
  - `POST /api/display/tasks/{id}/complete` : même logique que la route de l'app.
  - `PATCH /api/display/tasks/{id}` : reporter, changer la priorité ou supprimer (corbeille).
  - `POST /api/display/voice` : un fichier audio WAV d'au plus 60 s (un passage de la dictée, voir plus bas).
  - `POST /api/display/tasks` : crée les tâches validées sur l'appareil.
- **Dictée audio** : l'interface `LlmProvider` gagne `ParseAudio`.
  - **Gemini** reçoit l'audio en données incluses, avec le prompt habituel et une consigne de transcription. La réponse contient `transcript` et `tasks`.
  - Le fournisseur **`fake`** sert aux tests : il prend pour transcription le texte qui suit l'en-tête `FAKE:` du fichier.
  - L'audio n'est pas conservé sur le serveur.
  - **Dictée continue** : la carte découpe l'enregistrement (2 min au plus) aux pauses, sans rien changer au serveur. Une pause est un silence d'environ 0,8 s, mesuré par rapport au bruit de fond (`firmware/core/segmenter.h`). Chaque passage part vers `/api/display/voice` pendant que l'écoute continue, et ses tâches s'affichent sous le micro. Comme sur le web, chaque passage est analysé seul, sans le texte des précédents : le prompt ne change pas. Le relâchement de BOOT envoie la fin. Si aucune pause n'est détectée, tout part en un bloc, comme avant ; un passage est coupé de force à 50 s. Coût : un appel Gemini par passage au lieu d'un par dictée.
  - Offre gratuite acceptée par l'utilisateur, en sachant que Google peut utiliser ces contenus.
- **Ordre manuel côté serveur** : un portage Go du fractional indexing (`server/order`), vérifié sur `shared/fixtures/fractional_index.json`, place les tâches créées par l'appareil en fin de projet.
- **Développement avec la carte** : `make dev-device` publie la stack de dev sur le port 8092, sur toutes les interfaces du Mac (`compose.device.yml`). C'est une exception voulue à la règle « dev sur 127.0.0.1 seulement », réservée au réseau domestique, pour que la carte joigne le serveur en Wi-Fi.
- **Wi-Fi et serveur depuis un téléphone** : la carte ouvre un point d'accès « Farouk-XXXX » (WPA2, mot de passe tiré au hasard et affiché avec un QR code) et un portail captif : elle répond à toutes les requêtes DNS, et sa page de réglage (http://192.168.4.1) reçoit le Wi-Fi et l'adresse du serveur. Rien n'est enregistré avant que la carte ait rejoint ce Wi-Fi, que le serveur ait répondu sur `/api/health`, et que `/api/display/today` ait répondu 401 sans jeton (un serveur trop ancien ne connaît pas ces routes). L'adresse du serveur n'est donc jamais dans le firmware publié. Le générateur de QR code est celui de Project Nayuki (C, licence MIT), copié dans `firmware/core/`.
- **Mise à jour du firmware (OTA)** : le serveur propose le fichier `pb_data/firmware/farouk.bin` s'il est présent (`make firmware-publish` en dev, copie à la main en production). Il n'y a pas de manifeste : `GET /api/display/firmware` lit la version dans le descripteur d'application ESP-IDF de l'image, qui doit porter le nom de projet `farouk`, et renvoie `{version, size, sha256}`. `GET /api/display/firmware/farouk.bin` envoie l'image. Les deux routes exigent le jeton de l'écran. La carte propose toute version différente de la sienne (pas seulement plus récente), l'écrit dans l'autre emplacement OTA, vérifie la taille et l'empreinte, puis redémarre. Le retour arrière du bootloader est activé : une image qui ne tourne pas 30 s sans redémarrer est remplacée par la précédente. Aucune donnée n'est ajoutée à la base. Depuis que le projet s'appelle Farouk (anciennement Dory), le serveur accepte aussi les images au nom de projet `dory` et sert l'image à l'ancienne adresse `/api/display/firmware/dory.bin`, que demandent les cartes encore sous un firmware d'avant le renommage ; la carte garde son espace NVS `dory`, pour ne perdre ni Wi-Fi, ni serveur, ni jeton.

## Limites

- L'appareil ne gère ni les sous-tâches, ni la description, ni les photos. Il les laisse à l'app.
- Un jeton volé donne accès aux tâches du compte jusqu'à la suppression de l'écran dans le web.
