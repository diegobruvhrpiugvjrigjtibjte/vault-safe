#!/bin/sh
# Removes the app. The safe itself stays, encrypted, in ~/.config/Vault Safe.
# Toglie l'app. La cassaforte resta, cifrata, in ~/.config/Vault Safe.
DATA="${XDG_DATA_HOME:-$HOME/.local/share}"
DEST="$DATA/vault-safe-app"
rm -f "$HOME/.local/bin/vault-safe" "$DATA/applications/vault-safe.desktop" "$DATA/mime/packages/vault-safe.xml" "$DATA/icons/hicolor/256x256/apps/vault-safe.png"
update-mime-database "$DATA/mime" >/dev/null 2>&1 || true
[ -f "$DEST/vault-safe-bin" ] && rm -rf "$DEST"
echo "Vault Safe removed. Your safe is still in ${XDG_CONFIG_HOME:-$HOME/.config}/Vault Safe"
echo "Vault Safe rimosso. La tua cassaforte è ancora in ${XDG_CONFIG_HOME:-$HOME/.config}/Vault Safe"
