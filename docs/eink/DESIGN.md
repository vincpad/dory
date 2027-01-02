# Farouk sur écran e-ink (ESP32) — conception

Date : 2026-12-22 · Statut : validé (carte, mode portrait, ● coche directement, firmware dans ce dépôt)

Un petit appareil à poser sur un bureau ou une étagère. Il affiche les tâches du jour sans consommer d'énergie et permet de les cocher. On peut aussi ajouter des tâches en parlant. C'est un lanceur d'apps : « Tâches » d'abord, puis une liseuse et un lecteur de sons.

Projet de référence : [alxv2016/folloup-sticky, branche folloup-waveshare](https://github.com/alxv2016/folloup-sticky/tree/folloup-waveshare). On en reprend la carte, les contrôles et le principe d'envoyer l'audio à Gemini.

## 1. Matériel visé

**Waveshare ESP32-S3-ePaper-3.97**, comme le projet de référence (confirmé).

| Élément | Caractéristique | Ce qu'on en fait |
| --- | --- | --- |
| Écran | 3,97″, 800 × 480, noir et blanc, contrôleur SSD1677 | **Utilisé en portrait, 480 × 800.** Interface en 1 bit. Rafraîchissement partiel (~0,6 s) pour la sélection, complet (~3 s) en changeant d'écran. Le mode 4 gris est réservé à la liseuse. |
| Contrôles | Bascule 3 positions (▲ haut GPIO4, ● appui GPIO5, ▼ bas GPIO6), bouton BOOT (GPIO0), bouton PWR (via le PMIC AXP2101) | Voir § 3 |
| Audio | Codec ES8311, micro intégré, ampli NS4150B et sortie haut-parleur | Dictée, et plus tard l'app « Sons » |
| Mémoire | 8 Mo de PSRAM, 16 Mo de flash, microSD | 1 min d'audio ≈ 1,9 Mo, qui tient en PSRAM. Le cache et la file d'attente vont sur la carte. |
| Énergie | Batterie Li-ion, recharge USB-C, PMIC AXP2101, horloge PCF85063 | Veille légère, réveil par bouton ou minuteur |
| Réseau | Wi-Fi 2,4 GHz | Synchronisation avec le serveur Farouk |

## 2. Principes d'interface

- **Portrait, 480 × 800.** L'image est dessinée tournée de 90° dans le tampon d'écran.
  - Le sens (90° ou 270°) se choisit dans Réglages, pour que ▲ remonte toujours la liste quelle que soit la position de la bascule une fois l'appareil posé.
  - Ce sens est à vérifier sur la carte au premier essai.
  - Avec 480 px de large, la barre d'aide tient sur deux lignes, et les titres longs sont coupés avec « … ».
- **Noir sur blanc, gros texte** : 22 px pour les titres de tâches, 16 px pour les métadonnées. Sans couleur, le retard s'écrit « ! » devant la date.
- **Sélection = ligne inversée** (fond noir, texte blanc). C'est très lisible et se redessine en rafraîchissement partiel.
- **Une barre d'état en haut** : app ou vue courante, heure, état de synchro, Wi-Fi, batterie.
- **Une barre d'aide en bas** : elle rappelle ce que font les boutons sur l'écran courant. Avec cinq gestes et aucun écran tactile, c'est ce qui rend l'appareil utilisable sans notice.
- **Pas d'animation** : choix déjà fait pour l'app. Sur e-ink, chaque image coûte un rafraîchissement.
- **Le téléphone reste l'outil complet**. L'appareil sait consulter, cocher, reporter, supprimer et dicter. La description, les sous-tâches et les photos se gèrent ailleurs.

## 3. Boutons

### Gestes communs à toutes les apps

| Contrôle | Appui court | Appui maintenu |
| --- | --- | --- |
| ▲ / ▼ | Déplacer la sélection | Défiler par page (répétition) |
| ● (bascule enfoncée) | Action principale de l'écran : ouvrir, terminer, valider | Plus de 0,8 s : menu d'actions de l'élément sélectionné |
| BOOT | Retour. À la racine d'une app, retour au menu d'apps. | **Dicter**, partout, même depuis la veille : l'enregistrement dure tant qu'on tient le bouton, au plus 60 s. |
| PWR | Mettre en veille (écran de veille) ou réveiller | 1 s : menu Éteindre / Redémarrer. 6 s : coupure matérielle par le PMIC. |

Points de conception :
- **BOOT maintenu est réservé à la dictée dans tout l'appareil.** Un seul geste à retenir : « tenir BOOT, parler, lâcher ». Le bouton réveille aussi l'appareil, donc on peut dicter sans le rallumer d'abord.
- **Seuil d'appui long : 0,4 s pour BOOT, 0,8 s pour ●.** Un appui court déclenche son action au relâchement, pour ne pas se confondre avec un appui long.
- **Annuler** : après une action rapide comme cocher une tâche, un bandeau « Terminée · BOOT pour annuler » reste 5 s. Pendant ce temps, BOOT annule au lieu de revenir en arrière.

## 4. Écrans

### 4.1 Menu d'apps (accueil)

![Menu d'apps](mockups/01-accueil.svg)

- Une liste verticale pleine largeur, parce que la bascule ne va que vers le haut et le bas.
- En dessous, un aperçu de l'app sélectionnée. Pour « Tâches », ce sont les prochaines tâches du jour.
- Les apps pas encore disponibles s'affichent « Bientôt », sans pouvoir s'ouvrir.

### 4.2 Tâches : Aujourd'hui, À venir, Projets

![Tâches, aujourd'hui](mockups/02-taches-aujourdhui.svg)

- **Les mêmes vues que l'app.** « Aujourd'hui » a deux sections, En retard et Aujourd'hui. « À venir » est groupée par jour. « Projets » liste les projets, et ● ouvre un projet.
- **● coche directement la tâche sélectionnée** (décidé), avec le bandeau d'annulation de 5 s visible sur la maquette. Cocher est l'action la plus fréquente sur un écran posé sur un bureau.
- **Onglets** : ▲ depuis la première ligne donne le focus à la barre d'onglets. ● passe alors à l'onglet suivant, et ● long choisit l'espace affiché (Tous, Pro ou Perso).
- **Récurrence** : cocher une tâche récurrente la fait passer à sa prochaine occurrence, côté serveur, comme dans l'app.

### 4.3 Menu d'actions (● maintenu)

![Actions sur une tâche](mockups/03-actions.svg)

Il propose : Terminer, Reporter à demain, Reporter à lundi, Priorité, Supprimer. Supprimer envoie la tâche dans la corbeille, d'où elle se restaure.

### 4.4 Dictée

![Dictée en cours](mockups/04-dictee.svg)
![Validation des tâches comprises](mockups/05-validation.svg)

1. **Enregistrer** : on tient BOOT. L'écran « J'écoute… » montre la durée écoulée et le niveau du micro. Les deux se mettent à jour en rafraîchissement partiel, environ une fois par seconde.
2. **Envoyer** : on lâche BOOT. L'écran affiche « Analyse… », et l'audio part vers le serveur Farouk (§ 5).
3. **Valider** : l'appareil montre la phrase comprise et la liste des tâches, avec leur date, leur projet et leur priorité.
   - ● enregistre tout ;
   - ● long sur une tâche la retire ;
   - BOOT annule ;
   - BOOT maintenu recommence la dictée.
4. **Sans réseau** : l'audio est gardé sur la carte microSD. La barre d'état affiche « 1 dictée en attente ». L'envoi a lieu dès le retour du Wi-Fi, et la validation s'affiche au prochain réveil.

### 4.5 Veille

![Écran de veille](mockups/06-veille.svg)

- **Quand l'écran de veille s'affiche** : après 60 s sans action, ou sur un appui court sur PWR.
- **Contenu** : la date, le nombre de tâches et la liste du jour en grand. L'écran e-ink garde l'image sans courant.
- **Mise à jour** : un minuteur réveille l'appareil toutes les 30 minutes pour synchroniser. L'écran n'est redessiné que si la liste a changé.

## 5. Dictée : où transcrire l'audio ?

| Option | Faisable ? | Pour | Contre |
| --- | --- | --- | --- |
| Whisper sur l'ESP32-S3 | **Non** | Fonctionne hors ligne | Même le plus petit modèle Whisper est trop lourd pour 8 Mo de PSRAM et ce processeur. ESP-SR (Espressif) ne reconnaît que des commandes courtes, en anglais ou en chinois, pas une dictée libre en français. |
| **Gemini avec l'audio, via le serveur Farouk** (recommandé) | Oui | Un seul appel fait la transcription et l'analyse, avec le même prompt et le même schéma que `/api/parse`. Offre gratuite. La clé reste sur le serveur. | Il faut une connexion. Le quota est partagé avec l'analyse de texte. |
| Whisper auto-hébergé sur le NAS (faster-whisper), puis l'analyse de texte actuelle | Oui | Transcription locale et privée, sans quota | Un conteneur de plus, et la charge processeur du NAS. Il faut quand même un appel LLM pour l'analyse. À garder comme option plus tard, comme le fournisseur `ollama`. |

**Choix retenu (décidé le 2026-12-22) : Gemini avec l'audio, via le serveur.** Il respecte la règle existante : la clé API ne quitte jamais le serveur, et l'appareil ne parle qu'à Farouk.

**Chemin d'une dictée**
1. L'ESP32 enregistre en PCM 16 kHz, mono, 16 bits (≈ 32 Ko/s), dans un WAV en PSRAM.
2. Il envoie `POST /api/device/voice` (multipart, jeton d'appareil, fuseau horaire).
3. Le serveur appelle Gemini. Il ajoute à l'interface `LlmProvider` une méthode `ParseAudio`, qui envoie l'audio en données incluses (inline) avec le prompt de `server/parse/prompt.md` et une consigne de transcription.
4. Le serveur valide la réponse comme pour le texte : RRULE, projet, dates. Il renvoie `{transcript, tasks}`, sans rien créer.
5. L'appareil affiche la validation, puis envoie `POST /api/device/tasks` avec les tâches gardées.

**Contraintes du projet qui s'appliquent**
- **Tests** : `fake` reste le fournisseur des tests et de la CI. Il gagne une réponse figée pour l'audio.
- **Prompt** : toute modification du prompt passe par `make eval-parse` (manuel). Il faudra des cas audio enregistrés, ajoutés en accord avec vous.
- **Modèle** : il faut vérifier sur [ai.google.dev](https://ai.google.dev/gemini-api/docs/pricing) quel modèle Flash accepte l'audio dans l'offre gratuite au moment de l'implémentation. La [documentation audio](https://ai.google.dev/gemini-api/docs/audio) montre l'audio en entrée avec les modèles Flash. Le modèle restera configurable.
- **Données** : sur l'offre gratuite, Google peut utiliser les contenus envoyés pour améliorer ses produits. C'est déjà le cas pour les phrases analysées aujourd'hui, mais ici ce serait votre voix. Le serveur Farouk ne garde pas l'audio.

## 6. Liaison avec le serveur Farouk

- **Jumelage sans saisir de mot de passe sur l'appareil**
  1. Réglages → « Associer à Farouk » : l'appareil affiche un code de 6 caractères.
  2. Dans le web : Réglages → Appareils → saisir le code.
  3. Le serveur crée un **jeton d'appareil**, révocable, lié à votre compte et limité aux routes `/api/device/*`.
- **Nouvelle collection côté serveur** : `devices` (utilisateur, nom, empreinte du jeton, dernière connexion). C'est un ajout au modèle de données, à documenter dans un ADR. Il remplace l'idée de `GET /api/display` notée dans `todo.md`.
- **Routes**
  - `GET /api/device/today` : en retard, aujourd'hui et les prochains jours, avec les noms de projets, en JSON compact avec ETag. Le serveur calcule « aujourd'hui » dans le fuseau de l'utilisateur.
  - `POST /api/tasks/{id}/complete` : existe déjà. Elle est idempotente avec `occurrence_date` et accepte un `device_id`.
  - `PATCH` pour reporter ou supprimer une tâche.
  - `POST /api/device/voice` et `POST /api/device/tasks` pour la dictée.
- **Hors ligne** : la dernière liste est en cache sur la microSD. Les actions (cocher, reporter) attendent dans une file, rejouée à la reconnexion. Le principe est le même que la file d'attente Android.
- **Adresse du serveur** : saisie à la configuration, avec le Wi-Fi, sur le portail de l'appareil (point d'accès « Farouk-XXXX »). Elle n'apparaît jamais dans le dépôt ni dans le firmware publié.

## 7. Architecture du firmware et menu d'apps

- **Base**
  - ESP-IDF ≥ 5.5 (recommandé par Waveshare) et C++, comme le projet de référence.
  - Pilote d'écran : composant `waveshare/epaper_3in97`.
  - Affichage : un petit moteur de rendu 1 bit maison, avec une image de 48 Ko. Les polices sont générées à 3 tailles, avec les accents français, « », … et ’.
  - Audio : `esp_codec_dev` (ES8311). Réseau : `esp_http_client` en HTTPS.
  - Stockage : NVS pour les réglages et le jeton, microSD pour le cache, la file d'attente, puis les livres et les sons.
- **Contrat d'une app.** Le cadre gère lui-même les gestes globaux : BOOT maintenu (dictée), PWR et la veille.

  ```cpp
  class App {
   public:
    virtual const char* name() const = 0;              // « Tâches »
    virtual const Icon& icon() const = 0;              // 40×40, 1 bit
    virtual bool available() const { return true; }    // false : « Bientôt »
    virtual void enter(Context&) {}
    virtual void handle(Button, Gesture) = 0;          // ▲ ▼ ● (court, long) et BOOT court
    virtual void render(Canvas&) = 0;                  // image complète
    virtual Refresh refresh() const { return Refresh::Partial; }
    virtual bool keepAwake() const { return false; }   // ex. : un son en cours de lecture
    virtual void tick(uint32_t nowMs) {}               // minuteurs, synchro
    virtual void preview(Canvas&, Rect) {}             // aperçu dans le menu d'apps
  };
  ```

- **Apps prévues**
  - **Tâches** : ce document.
  - **Liseuse** (plus tard) :
    - livres EPUB ou TXT sur la microSD ;
    - ▲ / ▼ tournent les pages, ● ouvre le menu (chapitres, taille du texte, marque-page) ;
    - mode 4 gris possible pour le texte ;
    - la page courante reste affichée en veille.
  - **Sons** (fait le 2026-12-22) :
    - un aspirateur (grondement, souffle, moteur légèrement instable) et des bruits blanc, rose et brun, générés sur l'appareil (`core/sounds.cpp`, aucun fichier) ; `make firmware-sounds` les écrit en WAV pour les écouter sur le Mac ;
    - ▲ / ▼ choisissent le son, ● lance ; pendant la lecture, ▲ / ▼ règlent le volume (par 5 %, retenu) et ● arrête ; ● long règle une minuterie de 15, 30 ou 60 min ;
    - la lecture continue quand on quitte l'app (le menu d'apps et l'écran de veille l'affichent), se met en pause pendant une dictée, et empêche la veille légère ;
    - plus tard : des fichiers audio sur la microSD.
  - **Réglages** : Wi-Fi, association à Farouk, espace affiché, délai de veille, version. Les mises à jour du firmware par OTA depuis les releases GitHub viendront plus tard.

## 8. Rafraîchissement et énergie

- **Changement d'écran** : rafraîchissement complet.
- **Déplacement de la sélection, minuteur de dictée, bandeau d'annulation** : rafraîchissement partiel.
- **Rémanence** : un rafraîchissement complet est forcé après 10 partiels, ou après 60 s, pour effacer les traces.
- **Veille** : veille légère de l'ESP32. Réveil par BOOT, par PWR ou par le minuteur de synchro (30 min).
- **Autonomie** : à mesurer sur la carte. La capacité de la batterie n'est pas connue.

## 9. Décisions

Toutes prises le 2026-12-22 :

1. **Carte** : Waveshare ESP32-S3-ePaper-3.97.
2. **Orientation** : portrait, 480 × 800.
3. **● dans la liste** : coche directement, avec 5 s pour annuler avec BOOT. Le menu d'actions est sur ● maintenu.
4. **Emplacement du firmware** : un dossier `firmware/` dans ce dépôt. Les routes serveur (`/api/device/*`), leurs tests et la CI évoluent ainsi ensemble, ce qui simplifie les premières améliorations de l'app Tâches.
   - Compilation reproductible dans l'image Docker officielle `espressif/idf`, en suivant le modèle des commandes `make`.
   - Cibles prévues : `make firmware` (compilation) et `make firmware-flash` (flash par USB).
