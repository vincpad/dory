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
| `make firmware-console` | garde la console USB ouverte (ouvrir le port redémarre la carte) |
| `make firmware-shot` | capture de l'écran de la carte dans `firmware/build/shot.png` |

## Console USB

Avec `make firmware-console` lancé dans un terminal, depuis un autre :
`$(brew --prefix esptool)/libexec/bin/python firmware/tools/eink.py cmd "<commande>"`.

| Commande | Effet |
| --- | --- |
| `wifi <ssid> <mot de passe>` | enregistre le Wi-Fi et s'y connecte ; nom avec espaces : `wifi "Mon réseau" motdepasse` |
| `server <url>` | adresse du serveur Dory (`make dev-device` affiche celle du Mac) |
| `status` | état : Wi-Fi, association, heure, mémoire |
| `sync` | synchronise les tâches |
| `btn up\|down\|ok\|okl\|back\|hold\|release` | simule un bouton (`okl` : ● maintenu ; `hold`/`release` : BOOT maintenu puis relâché) |
| `shot` | image de l'écran (utilisée par `make firmware-shot`) |
| `flip` | retourne l'écran de 180° |
| `ambient` | affiche l'écran de veille |
| `unpair` · `nosleep 0\|1` · `pmic` · `reboot` | divers |

Sur batterie, la carte se met en veille légère après une minute sans action ; sur USB, elle affiche l'écran de veille
mais reste éveillée (console et flashage disponibles).

La mémoire flash d'origine de la carte est sauvegardée dans `firmware/.backup/` (non versionné) :
`esptool --chip esp32s3 write-flash 0 firmware/.backup/factory-*.bin` la restaure.
