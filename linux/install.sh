#!/bin/sh
# Installs Ratatoskr for the current user. Run it again to update.
set -e
dir=$(cd "$(dirname "$0")" && pwd)
share="$HOME/.local/share/ratatoskr"
bin="$HOME/.local/bin/ratatoskr"

# Old version (trackpad-helper): stop and remove it. Pairings are migrated.
systemctl --user disable --now trackpad-helper.service >/dev/null 2>&1 || true
rm -f "$HOME/.local/bin/trackpad-helper" "$HOME/.config/systemd/user/trackpad-helper.service" \
      "$HOME/.local/share/applications/trackpad-pair.desktop"

# Program
mkdir -p "$share" "$HOME/.local/bin"
rm -rf "$share/ratatoskr"
cp -r "$dir/ratatoskr" "$share/"
find "$share" -name __pycache__ -prune -exec rm -rf {} +
cat > "$bin" <<EOS
#!/bin/sh
PYTHONPATH="$share" exec python3 -m ratatoskr "\$@"
EOS
chmod 755 "$bin"

# Inter font (same as the app) and icon
mkdir -p "$HOME/.local/share/fonts/ratatoskr"
cp "$dir/../shared/src/commonMain/composeResources/font/"inter_*.ttf "$HOME/.local/share/fonts/ratatoskr/"
fc-cache -f "$HOME/.local/share/fonts/ratatoskr" >/dev/null 2>&1 || true
install -Dm644 "$dir/ratatoskr.svg" "$HOME/.local/share/icons/hicolor/scalable/apps/ratatoskr.svg"

# App menu entry
mkdir -p "$HOME/.local/share/applications"
sed "s|@LAUNCHER@|$bin|" "$dir/ratatoskr.desktop" > "$HOME/.local/share/applications/ratatoskr.desktop"

# Service
install -Dm644 "$dir/ratatoskr.service" "$HOME/.config/systemd/user/ratatoskr.service"
systemctl --user daemon-reload
systemctl --user enable ratatoskr.service >/dev/null 2>&1
systemctl --user restart ratatoskr.service

# uinput and USB permissions and firewall: asks for the password once, only if something is missing.
[ -n "$RATATOSKR_SKIP_FIX" ] || "$bin" fix || echo "Some fixes are still pending; the Ratatoskr window shows what is missing."
echo "Ratatoskr installed. Open \"Ratatoskr\" from the app menu."
