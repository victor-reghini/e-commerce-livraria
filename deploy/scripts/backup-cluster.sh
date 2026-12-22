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
kubectl -n $NS exec postgres-0 -- env PGPASSWORD="$PW" \
  pg_dump -U postgres -d ecommerce_db -Fc --no-owner --no-privileges > "$DEST/ecommerce_db.dump"
[ -s "$DEST/ecommerce_db.dump" ] || { echo "dump vazio!" >&2; exit 1; }
# valida o cabeçalho do formato custom do pg_dump ("PGDMP")
head -c5 "$DEST/ecommerce_db.dump" | grep -q PGDMP || { echo "dump inválido!" >&2; exit 1; }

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

find "$BACKUP_DIR" -mindepth 1 -maxdepth 1 -type d -mtime +"$RETENTION" -exec rm -rf {} +
