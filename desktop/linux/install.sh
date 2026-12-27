#!/bin/sh
# Installs Vault Safe for the current user, without root: applications menu + opening .vsafe backups.
# Installa Vault Safe per l'utente corrente, senza root: menu applicazioni + apertura dei backup .vsafe.
set -e
HERE="$(cd "$(dirname "$0")" && pwd)"
DATA="${XDG_DATA_HOME:-$HOME/.local/share}"
DEST="$DATA/vault-safe-app"
if [ "$HERE" = "$DEST" ]; then echo "Already installed here. / Già installato qui."; exit 0; fi
if [ -d "$DEST" ] && [ ! -f "$DEST/vault-safe-bin" ]; then echo "$DEST is not a Vault Safe folder. / non è una cartella di Vault Safe."; exit 1; fi
mkdir -p "$DATA/applications" "$DATA/icons/hicolor/256x256/apps" "$DATA/mime/packages" "$HOME/.local/bin"
rm -rf "$DEST"; mkdir -p "$DEST"; cp -a "$HERE/." "$DEST/"
cp "$HERE/vault-safe.png" "$DATA/icons/hicolor/256x256/apps/vault-safe.png"
ln -sf "$DEST/vault-safe" "$HOME/.local/bin/vault-safe"
cat > "$DATA/mime/packages/vault-safe.xml" <<'XML'
<?xml version="1.0" encoding="UTF-8"?>
<mime-info xmlns="http://www.freedesktop.org/standards/shared-mime-info">
  <mime-type type="application/x-vault-safe-backup"><comment>Vault Safe backup</comment><comment xml:lang="it">Backup di Vault Safe</comment><glob pattern="*.vsafe"/></mime-type>
</mime-info>
XML
cat > "$DATA/applications/vault-safe.desktop" <<DESK
[Desktop Entry]
Type=Application
Name=Vault Safe
Comment=An encrypted safe for photos, videos, documents and notes
Comment[it]=Una cassaforte cifrata per foto, video, documenti e note
Exec="$DEST/vault-safe" %f
Icon=vault-safe
Terminal=false
Categories=Utility;Security;
MimeType=application/x-vault-safe-backup;
StartupWMClass=vault-safe
DESK
update-mime-database "$DATA/mime" >/dev/null 2>&1 || true
update-desktop-database "$DATA/applications" >/dev/null 2>&1 || true
xdg-mime default vault-safe.desktop application/x-vault-safe-backup >/dev/null 2>&1 || true
echo "Vault Safe is installed. Find it in the applications menu, or run: $HOME/.local/bin/vault-safe"
echo "Vault Safe è installato. Cercalo nel menu delle applicazioni oppure esegui: $HOME/.local/bin/vault-safe"
