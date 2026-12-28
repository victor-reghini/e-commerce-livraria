#!/usr/bin/env bash
# ==============================================================================
# Backup do cluster (rodar NO SERVIDOR, como root):
#   - Postgres: pg_dump formato custom (restaurável com pg_restore)
#   - MinIO:    tar dos volumes (imagens e e-books)
#   - Segredos: exportação do Secret ecommerce-secrets (CONTÉM SENHAS — proteja o diretório)
# Retenção: BACKUP_RETENTION_DAYS (padrão 7). Destino: BACKUP_DIR (padrão /var/backups/ecommerce).
#
# Agendar (todo dia às 03:10):
#   echo '10 3 * * * root /opt/ecommerce/scripts/backup-cluster.sh >> /var/log/ecommerce-backup.log 2>&1' \
#     > /etc/cron.d/ecommerce-backup
#
# IMPORTANTE: isto guarda os backups NO MESMO servidor. Copie para fora (outro servidor,
# bucket S3, etc.) — se o disco do VPS for perdido, estes arquivos vão junto.
# ==============================================================================
set -euo pipefail
export KUBECONFIG=/etc/rancher/k3s/k3s.yaml
NS=ecommerce
BACKUP_DIR="${BACKUP_DIR:-/var/backups/ecommerce}"
RETENTION="${BACKUP_RETENTION_DAYS:-7}"
TS="$(date +%Y%m%d_%H%M%S)"
DEST="$BACKUP_DIR/$TS"

umask 077
mkdir -p "$DEST"
echo "[$(date -u +%FT%TZ)] backup -> $DEST"

PW="$(kubectl -n $NS get secret ecommerce-secrets -o jsonpath='{.data.POSTGRES_ADMIN_PASSWORD}' | base64 -d)"
# O dump é gerado num arquivo do pod e conferido por SHA256 depois de copiado: um fluxo cortado no "kubectl exec"
# geraria um backup incompleto com cabeçalho válido.
WANT="$(kubectl -n $NS exec postgres-0 -- env PGPASSWORD="$PW" sh -c \
  'umask 077; pg_dump -U postgres -d ecommerce_db -Fc --no-owner --no-privileges -f /tmp/backup.dump && sha256sum < /tmp/backup.dump' | cut -d' ' -f1)"
for _ in 1 2 3 4 5; do
  kubectl -n $NS exec postgres-0 -- cat /tmp/backup.dump > "$DEST/ecommerce_db.dump" || true
  GOT="$(sha256sum < "$DEST/ecommerce_db.dump" | cut -d' ' -f1)"; [ "$GOT" = "$WANT" ] && break
done
kubectl -n $NS exec postgres-0 -- rm -f /tmp/backup.dump
[ -n "$WANT" ] && [ "$GOT" = "$WANT" ] || { echo "o dump não foi copiado inteiro do pod!" >&2; exit 1; }
# valida o cabeçalho do formato custom do pg_dump ("PGDMP")
[ "$(head -c5 "$DEST/ecommerce_db.dump")" = PGDMP ] || { echo "dump inválido!" >&2; exit 1; }

# Contagem de linhas por tabela, para o teste de restauração conferir.
kubectl -n $NS exec postgres-0 -- env PGPASSWORD="$PW" sh -c "echo \"SELECT format('SELECT %L, count(*) FROM public.%I', tablename, tablename) FROM pg_tables WHERE schemaname = 'public' ORDER BY 1 \\\\gexec\" \
  | psql -U postgres -d ecommerce_db -At -v ON_ERROR_STOP=1" > "$DEST/table_counts.txt"
[ -s "$DEST/table_counts.txt" ] || { echo "contagem de tabelas vazia!" >&2; exit 1; }

MINIO_DIR="$(ls -d /var/lib/rancher/k3s/storage/pvc-*_${NS}_data-minio-0 2>/dev/null | head -1 || true)"
if [ -n "$MINIO_DIR" ]; then
  tar -czf "$DEST/minio-data.tar.gz" -C "$MINIO_DIR" .
else
  echo "AVISO: volume do MinIO não encontrado; objetos não foram copiados." >&2
fi

kubectl -n $NS get secret ecommerce-secrets -o yaml > "$DEST/ecommerce-secrets.yaml"

( cd "$DEST" && sha256sum * > SHA256SUMS.txt )
touch "$DEST/.complete"   # marcador: só backups completos são servidos para a cópia offsite
echo "[$(date -u +%FT%TZ)] ok: $(du -sh "$DEST" | cut -f1)"
"$(dirname "$0")/ops-metric.sh" ecommerce_backup_last_success_timestamp_seconds || true

find "$BACKUP_DIR" -mindepth 1 -maxdepth 1 -type d -mtime +"$RETENTION" -exec rm -rf {} +
