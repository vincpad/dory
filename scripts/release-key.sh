#!/usr/bin/env bash
# Creates the Android release signing key, once. Run it yourself: it prints
# secrets meant for you only.
#
# Keep the key and its password forever (password manager + a backup of the
# .jks): an app signed with another key cannot update the installed one, every
# phone would have to uninstall it (local data then comes back from the server).
set -euo pipefail

DIR="${1:-$HOME/.farouk-release}"
KEYSTORE="$DIR/farouk-release.jks"
ALIAS="farouk"

command -v keytool >/dev/null || { echo "keytool missing: install a JDK (e.g. JDK 21)" >&2; exit 1; }
if [[ -e "$KEYSTORE" ]]; then
  echo "$KEYSTORE already exists: not overwritten." >&2
  exit 1
fi

mkdir -p "$DIR"
chmod 700 "$DIR"
# PKCS12 keystores use one password for the store and the key.
PASSWORD=$(openssl rand -base64 32 | tr -d '/+=' | cut -c1-32)
keytool -genkeypair -v -keystore "$KEYSTORE" -storetype PKCS12 -alias "$ALIAS" \
  -keyalg RSA -keysize 4096 -validity 36500 \
  -storepass "$PASSWORD" -keypass "$PASSWORD" -dname "CN=Farouk" >/dev/null 2>&1
chmod 600 "$KEYSTORE"

cat <<EOF

Clé créée : $KEYSTORE

1. Gestionnaire de mots de passe : garde ce mot de passe et une copie du fichier .jks.
   Mot de passe : $PASSWORD

2. GitHub → dépôt farouk → Settings → Secrets and variables → Actions → New repository secret :
   FAROUK_KEYSTORE_BASE64   le contenu copié dans le presse-papiers ci-dessous
   FAROUK_KEYSTORE_PASSWORD $PASSWORD
   FAROUK_KEY_PASSWORD      $PASSWORD
   FAROUK_KEY_ALIAS         $ALIAS

EOF
if command -v pbcopy >/dev/null; then
  base64 < "$KEYSTORE" | tr -d '\n' | pbcopy
  echo "FAROUK_KEYSTORE_BASE64 est dans le presse-papiers (colle-le dans GitHub)."
else
  echo "FAROUK_KEYSTORE_BASE64 : base64 < $KEYSTORE | tr -d '\\n'"
fi
