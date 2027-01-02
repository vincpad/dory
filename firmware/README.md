# Firmware de l'écran e-ink (ESP32-S3)

Carte : Waveshare ESP32-S3-ePaper-3.97, utilisée en portrait. Conception : [docs/eink/DESIGN.md](../docs/eink/DESIGN.md) ;
choix techniques : [ADR 0011](../docs/decisions/0011-appareil-eink.md).

## Organisation

- `core/` : code C++ portable (dessin 1 bit, polices, écrans, navigation, modèle JSON). Compilé pour la carte et sur le Mac.
- `host/` : simulateur (rend chaque écran en PNG) et tests unitaires du cœur.
- `main/` : la partie propre à la carte (écran, boutons, Wi-Fi, HTTP, alimentation, console USB).
- `tools/` : génération des polices (Inter, OFL) et `eink.py` pour parler à la carte.

## Commandes

| Commande | Effet |
| --- | --- |
| `make firmware-test` | tests unitaires du cœur, sur le Mac |
| `make firmware-sim` | rend tous les écrans dans `firmware/build-host/screens/` |
| `make firmware` | compile le firmware (ESP-IDF 5.5.6 dans Docker) |
| `make firmware-flash` | flashe la carte branchée en USB (`brew install esptool`) |
| `make firmware-publish` | compile une nouvelle version et la propose aux écrans par Wi-Fi (stack `make dev`) : Réglages → Mise à jour |
| `make firmware-console` | garde la console USB ouverte (ouvrir le port redémarre la carte) |
| `make firmware-shot` | capture de l'écran de la carte dans `firmware/build/shot.png` |

## Wi-Fi et serveur depuis un téléphone

Au premier démarrage (aucun Wi-Fi enregistré), ou depuis Réglages → Wi-Fi et serveur, la carte ouvre son
propre point d'accès « Farouk-XXXX » (WPA2, mot de passe tiré au hasard et affiché) et montre un QR code pour le
rejoindre. Le téléphone ouvre alors la page de réglage tout seul : la carte répond à toutes les requêtes DNS
(portail captif). Sinon, la page est à http://192.168.4.1. On y choisit le Wi-Fi de la maison, son mot de
passe et l'adresse du serveur Farouk. La carte essaie ce Wi-Fi, puis `GET /api/health` sur le serveur, et
n'enregistre qu'en cas de succès. L'écran affiche le résultat, puis propose l'association à un compte. PWR ne
met pas la carte en veille pendant ce réglage.

## Console USB

Avec `make firmware-console` lancé dans un terminal, depuis un autre :
`$(brew --prefix esptool)/libexec/bin/python firmware/tools/eink.py cmd "<commande>"`.

| Commande | Effet |
| --- | --- |
| `wifi <ssid> <mot de passe>` | enregistre le Wi-Fi et s'y connecte ; nom avec espaces : `wifi "Mon réseau" motdepasse` |
| `server <url>` | adresse du serveur Farouk (`make dev-device` affiche celle du Mac) |
| `status` | état : Wi-Fi, association, heure, mémoire |
| `sync` | synchronise les tâches |
| `btn up\|down\|ok\|okl\|back\|hold\|release` | simule un bouton (`okl` : ● maintenu ; `hold`/`release` : BOOT maintenu puis relâché) |
| `shot` | image de l'écran (utilisée par `make firmware-shot`) |
| `flip` | retourne l'écran de 180° |
| `ambient` | affiche l'écran de veille (un bouton ramène les écrans) |
| `sleep` | comme un appui court sur PWR : écran de veille, puis veille légère |
| `meteo <lat> <lon> <lieu>` · `meteo off` | météo de l'écran de veille (Open-Meteo, sans clé), enregistrée sur la carte seulement |
| `sd` | relit la carte microSD et liste les sons |
| `setup` | ouvre le réglage Wi-Fi et serveur (point d'accès) |
| `unpair` · `nosleep 0\|1` · `pmic` · `reboot` | divers |

Sur batterie, la carte se met en veille légère après une minute sans action ; sur USB, elle affiche l'écran de veille
mais reste éveillée (console et flashage disponibles). Un appui court sur PWR affiche l'écran de veille
(date, météo, tâches) puis met la carte en veille, même sur USB ; elle se réveille toutes les 30 minutes pour
rafraîchir tâches et météo, ou à l'appui d'un bouton. Si un son joue, elle reste éveillée.

## Dictée

Un appui de 0,4 s sur BOOT lance l'enregistrement (2 min au plus), sans avoir à rester appuyé ; un appui
court sur BOOT ou ● le termine, ● long l'annule (garder BOOT enfoncé plus de 2 s puis le relâcher termine
aussi). À chaque pause (environ 0,8 s de silence), le passage terminé part au serveur pendant que l'écoute
continue, et ses tâches s'affichent sous le micro. L'écran de validation reprend ensuite toutes les tâches ;
un passage que le serveur n'a pas pu analyser y apparaît en dernière ligne, et ● le renvoie (l'audio reste
sur la carte jusqu'à la dictée suivante). La console affiche `passage N ends at … ms (noise … dB)`
à chaque coupure, ce qui aide à régler le seuil (`core/segmenter.h`).

## Mise à jour par Wi-Fi (OTA)

Chaque `make firmware` porte sa propre version (`git describe` + heure de compilation). `make firmware-publish`
dépose l'image dans `pb_data/firmware/farouk.bin` du serveur de dev ; sur l'écran, Réglages → Mise à jour la trouve,
la télécharge dans l'autre emplacement (2 × 4 Mo), vérifie l'empreinte SHA-256 et redémarre. Si la nouvelle version
redémarre avant d'avoir tourné 30 s, le bootloader revient à l'ancienne. En production, copier `farouk.bin` dans le
dossier `firmware/` du volume `pb_data`.

## Sons sur la carte microSD

Carte formatée en FAT32 (« MS-DOS (FAT) » dans Utilitaire de disque ; exFAT n'est pas géré), fichiers WAV PCM
16 bits (8 à 48 kHz, mono ou stéréo) dans un dossier `sons/` à la racine. Ils apparaissent en tête de l'app Sons,
lus en boucle. Conversion sur Mac : `afconvert -f WAVE -d LEI16@44100 entree.mp3 sons/aspirateur.wav`.
Sans sortir la carte : Sons → « Carte SD sur l'ordinateur » la présente au Mac comme une clé USB (TinyUSB,
stockage de masse). L'ESP32-S3 n'a qu'un seul contrôleur USB : pendant ce mode, la console série USB disparaît
(et `make firmware-flash` ne trouve plus la carte). Éjecter le disque sur le Mac, puis ● : l'écran redémarre et la
console revient.
Pour une boucle sans à-coup, choisir un enregistrement prévu pour boucler (« loop »), par exemple sous licence CC0.

La mémoire flash d'origine de la carte est sauvegardée dans `firmware/.backup/` (non versionné) :
`esptool --chip esp32s3 write-flash 0 firmware/.backup/factory-*.bin` la restaure.
