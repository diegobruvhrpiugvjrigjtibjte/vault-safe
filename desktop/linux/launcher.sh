#!/bin/sh
# Starts Vault Safe. The Chromium sandbox stays on wherever this system allows it to a normal user.
# Avvia Vault Safe. La sandbox di Chromium resta accesa dove il sistema la permette a un utente normale.
HERE="$(dirname "$(readlink -f "$0")")"
if [ "$(id -u)" != 0 ] && unshare -Ur true 2>/dev/null; then
  exec "$HERE/vault-safe-bin" "$@"
fi
exec "$HERE/vault-safe-bin" --no-sandbox "$@"
