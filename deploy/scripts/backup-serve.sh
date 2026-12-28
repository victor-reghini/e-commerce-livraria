#!/usr/bin/env bash
# ==============================================================================
# COMANDO FORÇADO da chave de backup offsite.
# Instalado no VPS em /opt/ecommerce/scripts/ e referenciado em /root/.ssh/authorized_keys:
#   restrict,command="/opt/ecommerce/scripts/backup-serve.sh" ssh-ed25519 AAAA... offsite-backup-pull
# Quem tem essa chave só consegue: "latest" (nome do backup mais recente), "get <nome>" (tar do backup) e os avisos
# "ack <nome>" (cópia externa verificada) e "drill <nome>" (restauração testada), que só gravam a data para os alertas.
# Não abre shell, não lê nem altera mais nada e não aceita outro comando.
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
  get|ack|drill)
    [[ "${arg:-}" =~ ^[0-9]{8}_[0-9]{6}$ ]] || { echo "nome inválido" >&2; exit 2; }
    [ "$cmd" = drill ] || [ -f "$BASE/$arg/.complete" ] || { echo "backup inexistente ou incompleto" >&2; exit 3; }
    case "$cmd" in
      get)   exec tar -C "$BASE" -cf - "$arg" ;;
      ack)   exec "$(dirname "$0")/ops-metric.sh" ecommerce_offsite_last_success_timestamp_seconds ;;
      drill) exec "$(dirname "$0")/ops-metric.sh" ecommerce_restore_drill_last_success_timestamp_seconds ;;
    esac ;;
  *) echo "comandos permitidos: latest | get|ack|drill <AAAAMMDD_HHMMSS>" >&2; exit 1 ;;
esac
