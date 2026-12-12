#!/bin/sh
# Instala o Ratatoskr para o usuário atual. Pode rodar de novo para atualizar.
set -e
dir=$(cd "$(dirname "$0")" && pwd)
share="$HOME/.local/share/ratatoskr"
bin="$HOME/.local/bin/ratatoskr"

# Versão antiga (trackpad-helper): desliga e remove. Os pareamentos são migrados.
systemctl --user disable --now trackpad-helper.service >/dev/null 2>&1 || true
rm -f "$HOME/.local/bin/trackpad-helper" "$HOME/.config/systemd/user/trackpad-helper.service" \
      "$HOME/.local/share/applications/trackpad-pair.desktop"

# Programa
mkdir -p "$share" "$HOME/.local/bin"
rm -rf "$share/ratatoskr"
cp -r "$dir/ratatoskr" "$share/"
find "$share" -name __pycache__ -prune -exec rm -rf {} +
cat > "$bin" <<EOS
#!/bin/sh
PYTHONPATH="$share" exec python3 -m ratatoskr "\$@"
EOS
chmod 755 "$bin"

# Fonte Inter (a mesma do app) e ícone
mkdir -p "$HOME/.local/share/fonts/ratatoskr"
cp "$dir/../app/src/main/res/font/"inter_*.ttf "$HOME/.local/share/fonts/ratatoskr/"
fc-cache -f "$HOME/.local/share/fonts/ratatoskr" >/dev/null 2>&1 || true
install -Dm644 "$dir/ratatoskr.svg" "$HOME/.local/share/icons/hicolor/scalable/apps/ratatoskr.svg"

# Atalho no menu de apps
mkdir -p "$HOME/.local/share/applications"
sed "s|@LAUNCHER@|$bin|" "$dir/ratatoskr.desktop" > "$HOME/.local/share/applications/ratatoskr.desktop"

# Serviço
install -Dm644 "$dir/ratatoskr.service" "$HOME/.config/systemd/user/ratatoskr.service"
systemctl --user daemon-reload
systemctl --user enable ratatoskr.service >/dev/null 2>&1
systemctl --user restart ratatoskr.service

# Permissões de uinput e USB e firewall: pede a senha uma vez, só se faltar algo.
[ -n "$RATATOSKR_SKIP_FIX" ] || "$bin" fix || echo "Algumas correções ficaram pendentes; a janela do Ratatoskr mostra o que falta."
echo "Ratatoskr instalado. Abra \"Ratatoskr\" no menu de apps."
