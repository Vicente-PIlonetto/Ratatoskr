#!/bin/sh
# Instala o trackpad-helper para o usuário atual (sem sudo).
set -e
dir=$(cd "$(dirname "$0")" && pwd)
install -Dm755 "$dir/trackpad-helper" "$HOME/.local/bin/trackpad-helper"
mkdir -p "$HOME/.local/share/applications"
sed -e "s|@TERMINAL@|$(command -v "${TERMINAL:-kitty}")|" -e "s|@HELPER@|$HOME/.local/bin/trackpad-helper|" \
    "$dir/trackpad-pair.desktop" > "$HOME/.local/share/applications/trackpad-pair.desktop"
install -Dm644 "$dir/trackpad-helper.service" "$HOME/.config/systemd/user/trackpad-helper.service"
systemctl --user daemon-reload
systemctl --user enable --now trackpad-helper.service
echo "Instalado. Estado: systemctl --user status trackpad-helper"
if ! [ -w /dev/uinput ]; then
    echo "Atenção: sem permissão de escrita em /dev/uinput. Veja a seção uinput do README."
fi
