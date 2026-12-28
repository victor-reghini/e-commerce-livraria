#!/usr/bin/env bash
# Restaura um backup no cluster k3s (rodar NO SERVIDOR, como root). SOBRESCREVE o banco e os arquivos.
#   restore-backup.sh <backup> [--inspect]
#   FORCE=1 restore-backup.sh <backup>     # exigido quando o banco já tem dados
#
# <backup> pode ser:
#   - um backup diário: a pasta /var/backups/ecommerce/<AAAAMMDD_HHMMSS> ou um .tar dela
#       ecommerce_db.dump   minio-data.tar.gz (volume do MinIO)   table_counts.txt   SHA256SUMS.txt
#   - o pacote inicial "ecommerce-test-env-*.tar"
#       db/ecommerce_db.dump   db/table_counts.txt   minio/ecommerce-media/   minio/ecommerce-ebooks/
# Num servidor novo, rode ANTES do 1º deploy do backend (senão o Flyway cria um schema vazio).
set -euo pipefail
SRC="${1:?uso: restore-backup.sh <pasta ou arquivo.tar> [--inspect]}"
export KUBECONFIG=/etc/rancher/k3s/k3s.yaml
NS=ecommerce
APP_DIR=/opt/ecommerce

echo ">> Conteúdo do backup (sem objetos do MinIO):"
if [ -d "$SRC" ]; then ls -lh "$SRC"; else tar -tf "$SRC" | grep -v '/minio/' | head -40; fi
[ "${2:-}" = "--inspect" ] && exit 0

WORK="$(mktemp -d /var/tmp/restore.XXXXXX)"; trap 'rm -rf "$WORK"' EXIT
if [ -d "$SRC" ]; then
  BK="$(cd "$SRC" && pwd)"
else
  tar -xf "$SRC" -C "$WORK" --no-same-owner --no-same-permissions
  if [ -n "$(find "$WORK" -type l -print -quit)" ]; then echo "Backup contém symlinks — abortando."; exit 1; fi
  BK="$(find "$WORK" -maxdepth 3 -name ecommerce_db.dump -printf '%h\n' | head -1)"; BK="${BK%/db}"
fi
if   [ -f "$BK/ecommerce_db.dump" ];    then DAILY=1; DUMP="$BK/ecommerce_db.dump";    COUNTS="$BK/table_counts.txt"
elif [ -f "$BK/db/ecommerce_db.dump" ]; then DAILY=0; DUMP="$BK/db/ecommerce_db.dump"; COUNTS="$BK/db/table_counts.txt"
else echo "ecommerce_db.dump não encontrado."; exit 1; fi

if [ -f "$BK/SHA256SUMS.txt" ]; then
  echo ">> Validando checksums"; (cd "$BK" && sha256sum -c --quiet SHA256SUMS.txt) || { echo "Checksum inválido."; exit 1; }
fi

# URL pública do MinIO (as imagens no banco apontam para http://localhost:9000)
[ -f "$APP_DIR/host.env" ] && { set -a; . "$APP_DIR/host.env"; set +a; }
MEDIA_BASE_URL="${MEDIA_BASE_URL:-https://${S3_HOST:?S3_HOST não definido (rode o bootstrap antes)}}"

kubectl -n $NS rollout status statefulset/postgres --timeout=300s
kubectl -n $NS rollout status statefulset/minio --timeout=300s
ADMIN_PW="$(kubectl -n $NS get secret ecommerce-secrets -o jsonpath='{.data.POSTGRES_ADMIN_PASSWORD}' | base64 -d)"
pg() { kubectl -n $NS exec -i postgres-0 -- env PGPASSWORD="$ADMIN_PW" "$@"; }

TABLES="$(pg psql -U postgres -d ecommerce_db -tAc "select count(*) from information_schema.tables where table_schema='public'" | tr -d '[:space:]')"
if [ "$TABLES" -gt 0 ] && [ "${FORCE:-0}" != 1 ]; then
  echo "O banco já tem $TABLES tabelas. Reexecute com FORCE=1 para SOBRESCREVER."; exit 1
fi
if kubectl -n $NS get deploy backend >/dev/null 2>&1; then
  kubectl -n $NS scale deploy/backend --replicas=0 2>/dev/null || true
fi

echo ">> Enviando o dump ao pod"
# "kubectl exec -i" pode entregar a entrada CORTADA e mesmo assim terminar com sucesso (visto em 28/12/2026). Por isso o dump
# vai para um arquivo, é conferido por SHA256 e só então o banco atual é apagado.
WANT="$(sha256sum < "$DUMP" | cut -d' ' -f1)"; GOT=""
for _ in 1 2 3 4 5; do
  GOT="$(kubectl -n $NS exec -i postgres-0 -- sh -c 'umask 077; cat > /tmp/restore.dump; sha256sum < /tmp/restore.dump' < "$DUMP" | cut -d' ' -f1)" || true
  [ "$GOT" = "$WANT" ] && break
done
[ "$GOT" = "$WANT" ] || { echo "O dump não chegou inteiro ao pod; nada foi alterado."; exit 1; }

echo ">> Recriando schema public vazio"
pg psql -v ON_ERROR_STOP=1 -U postgres -d postgres -c \
  "SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname='ecommerce_db' AND pid<>pg_backend_pid()" >/dev/null
pg psql -v ON_ERROR_STOP=1 -U postgres -d ecommerce_db -q <<'SQL'
DROP SCHEMA IF EXISTS public CASCADE;
CREATE SCHEMA public AUTHORIZATION ecommerce_user;
GRANT ALL ON SCHEMA public TO ecommerce_user;
SQL

echo ">> Restaurando dump (objetos ficam com o dono ecommerce_user, não-superuser)"
pg sh -c 'pg_restore -U postgres -d ecommerce_db --no-owner --no-privileges --role=ecommerce_user --exit-on-error /tmp/restore.dump; rc=$?; rm -f /tmp/restore.dump; exit $rc' </dev/null

echo ">> Reescrevendo URLs de mídia para $MEDIA_BASE_URL"
ESC="${MEDIA_BASE_URL//\'/\'\'}"
pg psql -v ON_ERROR_STOP=1 -U postgres -d ecommerce_db -q <<SQL
UPDATE product_images SET image_url = replace(image_url,'http://localhost:9000','${ESC}')
 WHERE image_url LIKE 'http://localhost:9000%';
UPDATE tenants SET settings_json = replace(settings_json::text,'http://localhost:9000','${ESC}')::jsonb
 WHERE settings_json::text LIKE '%http://localhost:9000%';
SQL

if [ "$DAILY" = 1 ] && [ -f "$BK/minio-data.tar.gz" ]; then
  echo ">> Restaurando o volume do MinIO"
  VOL="$(kubectl get pv "$(kubectl -n $NS get pvc data-minio-0 -o jsonpath='{.spec.volumeName}')" -o jsonpath='{.spec.local.path}{.spec.hostPath.path}')"
  [ -n "$VOL" ] && [ -d "$VOL" ] || { echo "Volume do MinIO não encontrado."; exit 1; }
  kubectl -n $NS scale statefulset/minio --replicas=0
  kubectl -n $NS wait --for=delete pod/minio-0 --timeout=120s
  OLD="$VOL.antes-$(date +%Y%m%d_%H%M%S)"   # o conteúdo atual é guardado, não apagado
  mkdir "$OLD"; find "$VOL" -mindepth 1 -maxdepth 1 -exec mv -t "$OLD" {} +
  tar -xzf "$BK/minio-data.tar.gz" -C "$VOL"
  kubectl -n $NS scale statefulset/minio --replicas=1
  kubectl -n $NS rollout status statefulset/minio --timeout=300s
  echo "   conteúdo anterior guardado em $OLD (apague quando não precisar mais)"
elif [ "$DAILY" = 0 ]; then
echo ">> Enviando objetos ao MinIO (port-forward + boto3)"
# (kubectl cp não funciona: a imagem do mc não tem tar)
command -v python3 >/dev/null && python3 -c "import boto3" 2>/dev/null || apt-get install -y -qq python3-boto3 >/dev/null
MPW="$(kubectl -n $NS get secret ecommerce-secrets -o jsonpath='{.data.MINIO_ROOT_PASSWORD}' | base64 -d)"
kubectl -n $NS port-forward svc/minio 19000:9000 >/dev/null 2>&1 & PF=$!
trap 'kill $PF 2>/dev/null; rm -rf "$WORK"' EXIT
sleep 4
python3 - "$BK/minio" "$MPW" <<'PY'
import boto3, os, sys, mimetypes
from botocore.client import Config
root, pw = sys.argv[1], sys.argv[2]
s3 = boto3.client("s3", endpoint_url="http://127.0.0.1:19000", aws_access_key_id="minio_admin",
                  aws_secret_access_key=pw, region_name="us-east-1", config=Config(s3={"addressing_style": "path"}))
for bucket in ("ecommerce-media", "ecommerce-ebooks"):
    base, n = os.path.join(root, bucket), 0
    for d, _, files in os.walk(base):
        for f in files:
            p = os.path.join(d, f)
            ct = mimetypes.guess_type(f)[0] or "application/octet-stream"
            s3.upload_file(p, bucket, os.path.relpath(p, base), ExtraArgs={"ContentType": ct}); n += 1
    print(bucket, "enviados:", n, flush=True)
PY
kill $PF 2>/dev/null || true
fi

echo ">> Verificando contagens (tabela | esperado | atual)"
BAD=0
if [ -f "$COUNTS" ]; then
  while IFS='|' read -r t exp; do
    [ -z "$t" ] && continue
    act="$(pg psql -U postgres -d ecommerce_db -tAc "select count(*) from public.\"$t\"" </dev/null | tr -d '[:space:]')"
    if [ "$act" = "$exp" ]; then s=OK; else s=DIVERGENTE; BAD=1; fi
    printf '%-32s %8s %8s  %s\n' "$t" "$exp" "$act" "$s"
  done < "$COUNTS" | tee "$WORK/counts.txt"
  grep DIVERGENTE "$WORK/counts.txt" && BAD=1 || echo "todas as tabelas conferem"
fi
[ "$BAD" = 0 ] || { echo "ATENÇÃO: há divergências acima."; exit 2; }
if kubectl -n $NS get deploy backend >/dev/null 2>&1; then
  kubectl -n $NS scale deploy/backend --replicas=2; echo ">> Restore concluído; backend religado."
else
  echo ">> Restore concluído. Agora faça o deploy do backend (pipeline ou remote-deploy.sh)."
fi
