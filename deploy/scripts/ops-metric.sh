#!/usr/bin/env bash
# Registra "isto deu certo agora" para o Prometheus (node-exporter, textfile collector). Usado pelos scripts de backup;
# os alertas BackupAtrasado, CopiaExternaAtrasada e TesteDeRestoreAtrasado comparam essa data com a hora atual.
#   ops-metric.sh <nome_da_metrica>
set -euo pipefail
[[ "${1:-}" =~ ^ecommerce_[a-z_]+_timestamp_seconds$ ]] || { echo "nome de métrica inválido" >&2; exit 2; }
DIR="${OPS_METRICS_DIR:-/var/lib/ecommerce-metrics}"
umask 022
mkdir -p "$DIR"
printf '# TYPE %s gauge\n%s %s\n' "$1" "$1" "$(date +%s)" > "$DIR/$1.tmp"
mv "$DIR/$1.tmp" "$DIR/$1.prom"
