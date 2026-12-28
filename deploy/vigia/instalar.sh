#!/usr/bin/env bash
# Instala ou atualiza o vigia externo NO SERVIDOR DE CASA, com o usuário comum (sem root). Não remove nada do servidor.
# Antes, crie ~/.config/ecommerce-vigia/env a partir de env.example.
set -euo pipefail
cd "$(dirname "$0")"
CONF="$HOME/.config/ecommerce-vigia/env"
[ -f "$CONF" ] || { echo "Crie $CONF a partir de env.example." >&2; exit 1; }
chmod 600 "$CONF"
mkdir -p "$HOME/ecommerce-vigia" "$HOME/.config/systemd/user"
install -m 755 vigia.sh "$HOME/ecommerce-vigia/vigia.sh"
install -m 644 ecommerce-vigia.service ecommerce-vigia.timer "$HOME/.config/systemd/user/"
"$HOME/ecommerce-vigia/vigia.sh" teste
export XDG_RUNTIME_DIR="${XDG_RUNTIME_DIR:-/run/user/$(id -u)}"
systemctl --user daemon-reload
systemctl --user enable --now ecommerce-vigia.timer
if [ "$(loginctl show-user "$USER" -p Linger --value 2>/dev/null)" != yes ]; then
  loginctl enable-linger "$USER" 2>/dev/null || echo "ATENÇÃO: rode 'sudo loginctl enable-linger $USER', senão o vigia para quando você sair da sessão." >&2
fi
systemctl --user list-timers ecommerce-vigia.timer --no-pager
