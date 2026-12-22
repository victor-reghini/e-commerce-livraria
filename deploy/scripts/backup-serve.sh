#!/usr/bin/env bash
# ==============================================================================
# COMANDO FORÇADO da chave de backup offsite (somente leitura).
# Instalado no VPS em /opt/ecommerce/scripts/ e referenciado em /root/.ssh/authorized_keys:
#   restrict,command="/opt/ecommerce/scripts/backup-serve.sh" ssh-ed25519 AAAA... offsite-backup-pull
# Quem tem essa chave só consegue: "latest" (nome do backup mais recente) e "get <nome>" (tar do backup).
# Não abre shell, não escreve nada e não aceita outro comando.
# ==============================================================================
set -euo pipefail
BASE=/var/backups/ecommerce
read -r cmd arg <<<"${SSH_ORIGINAL_COMMAND:-}"
latest() { # só considera backups COMPLETOS (têm o marcador .complete gravado pelo backup-cluster.sh)
  for d in $(ls -1 "$BASE" | sort -r); do [ -f "$BASE/$d/.complete" ] && { echo "$d"; return; }; done
  return 1
}
case "${cmd:-}" in
  latest) latest ;;
  get)
    [[ "${arg:-}" =~ ^[0-9]{8}_[0-9]{6}$ ]] || { echo "nome inválido" >&2; exit 2; }
    [ -f "$BASE/$arg/.complete" ] || { echo "backup inexistente ou incompleto" >&2; exit 3; }
    exec tar -C "$BASE" -cf - "$arg" ;;
  *) echo "comandos permitidos: latest | get <AAAAMMDD_HHMMSS>" >&2; exit 1 ;;
esac
