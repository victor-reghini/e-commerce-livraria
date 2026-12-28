#!/usr/bin/env bash
# ==============================================================================
# Teste de restauração (rodar no SERVIDOR DE CASA que guarda a cópia externa; precisa de Docker).
# Sobe um Postgres e um MinIO descartáveis, restaura neles o backup mais recente e confere:
#   - SHA256 dos arquivos            - dump restaura sem erro, com contagem de linhas igual à do dia do backup
#   - versão do banco (Flyway)       - uma amostra de imagens do catálogo realmente abre no MinIO restaurado
# Não toca em produção nem altera o backup. No fim apaga só o que ele mesmo criou.
#   restore-drill.sh [AAAAMMDD_HHMMSS]      (padrão: o backup verificado mais recente)
# Config: a mesma da cópia externa (~/.config/ecommerce-offsite/env). Relatório: $DEST_DIR/RESTORE.txt
# ==============================================================================
set -euo pipefail
CONF="${OFFSITE_CONF:-$HOME/.config/ecommerce-offsite/env}"
# shellcheck disable=SC1090
[ -f "$CONF" ] && . "$CONF"
DEST_DIR="${DEST_DIR:-/mnt/hd/Backups/ecommerce-livraria}"
KEY="${KEY:-$HOME/.ssh/vps_backup}"
SAMPLE="${DRILL_IMAGE_SAMPLE:-30}"
umask 077
START="$(date +%s)"

NAME="${1:-}"
if [ -z "$NAME" ]; then
  for d in "$DEST_DIR"/2*_*/; do if [ -f "$d/.verified" ]; then NAME="$(basename "$d")"; fi; done
fi
[[ "$NAME" =~ ^[0-9]{8}_[0-9]{6}$ ]] || { echo "Nenhum backup verificado em $DEST_DIR." >&2; exit 1; }
BK="$DEST_DIR/$NAME"
ID="drill-$$"
WORK="$(mktemp -d "$DEST_DIR/.drill.XXXXXX")"
REPORT="$WORK/relatorio"
cleanup() { docker rm -f "$ID-pg" "$ID-minio" >/dev/null 2>&1 || true; docker network rm "$ID" >/dev/null 2>&1 || true; rm -rf "$WORK"; }
say() { echo "$*" | tee -a "$REPORT"; }
finish() {
  local rc=$?
  if [ "$rc" = 0 ]; then say "RESULTADO: OK em $(($(date +%s) - START)) s"; else say "RESULTADO: FALHA (código $rc) — veja a última linha acima"; fi
  cp "$REPORT" "$DEST_DIR/RESTORE.txt"; cleanup
}
trap finish EXIT
say "Teste de restauração de $NAME em $(date -Is), $(hostname)"

( cd "$BK" && sha256sum -c --quiet SHA256SUMS.txt ) || { say "SHA256 não confere"; exit 1; }
say "SHA256: ok"

docker network create --internal "$ID" >/dev/null   # sem saída para a internet: o dump tem dados reais
docker run -d --name "$ID-pg" --network "$ID" -e POSTGRES_HOST_AUTH_METHOD=trust postgres:16-alpine >/dev/null
sql() { docker exec -i "$ID-pg" psql -U postgres -v ON_ERROR_STOP=1 -At "$@"; }
for _ in $(seq 60); do sql -h 127.0.0.1 -c 'select 1' >/dev/null 2>&1 && break; sleep 1; done
sql -q -c 'CREATE ROLE ecommerce_user LOGIN NOSUPERUSER NOBYPASSRLS' -c 'CREATE DATABASE ecommerce_db OWNER ecommerce_user'
docker cp -q "$BK/ecommerce_db.dump" "$ID-pg:/tmp/r.dump"
docker exec "$ID-pg" pg_restore -U postgres -d ecommerce_db --no-owner --no-privileges --role=ecommerce_user --exit-on-error /tmp/r.dump \
  || { say "pg_restore falhou"; exit 1; }
say "Banco: restaurado, versão $(sql -d ecommerce_db -c "select version from flyway_schema_history where success order by installed_rank desc limit 1")"

sql -d ecommerce_db > "$WORK/counts" <<'SQL'
SELECT format('SELECT %L, count(*) FROM public.%I', tablename, tablename) FROM pg_tables WHERE schemaname = 'public' ORDER BY 1 \gexec
SQL
if [ -f "$BK/table_counts.txt" ]; then
  # O dump e a contagem são feitos com segundos de diferença; uma venda no meio não é defeito.
  BAD="$(join -t'|' -a1 "$BK/table_counts.txt" "$WORK/counts" | awk -F'|' '{d=$2-$3; if (d<0) d=-d; if (NF<3 || d>5+$2*0.01) print $1": esperado "$2", restaurado "($3==""?"nada":$3)}')"
  [ -z "$BAD" ] || { say "Contagens divergentes: $BAD"; exit 1; }
  say "Contagens: $(wc -l < "$WORK/counts") tabelas conferem"
else
  say "Contagens: backup sem table_counts.txt (gerado antes de 28/12/2026); só confiro que há dados"
fi
for t in tenants users products skus; do
  n="$(awk -F'|' -v t="$t" '$1==t{print $2}' "$WORK/counts")"
  [ "${n:-0}" -gt 0 ] || { say "Tabela $t vazia"; exit 1; }
  say "  $t: $n"
done

if [ -f "$BK/minio-data.tar.gz" ]; then
  mkdir "$WORK/minio"; tar -xzf "$BK/minio-data.tar.gz" -C "$WORK/minio" --no-same-owner --no-same-permissions
  docker run -d --name "$ID-minio" --network "$ID" --user "$(id -u):$(id -g)" -e MINIO_ROOT_USER=drill -e MINIO_ROOT_PASSWORD="$(head -c 16 /dev/urandom | od -An -tx1 | tr -d ' \n')" \
    -v "$WORK/minio:/data" pgsty/minio:latest server /data >/dev/null
  IP="$(docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$ID-minio")"
  for _ in $(seq 60); do curl -fsS -m 2 -o /dev/null "http://$IP:9000/minio/health/live" 2>/dev/null && break; sleep 1; done
  sql -d ecommerce_db -v n="$SAMPLE" > "$WORK/imagens" <<'SQL'
SELECT substring(image_url from '/(ecommerce-media/.*)$') FROM product_images WHERE image_url LIKE '%/ecommerce-media/%' ORDER BY random() LIMIT :n;
SQL
  ok=0; total=0
  while IFS= read -r path; do
    total=$((total + 1))
    if [ "$(curl -s -m 10 -o "$WORK/img" -w '%{http_code}' "http://$IP:9000/$path")" = 200 ] && [ -s "$WORK/img" ]; then ok=$((ok + 1)); else say "  não abriu: $path"; fi
  done < "$WORK/imagens"
  say "Imagens: $ok de $total da amostra abrem"
  [ "$ok" = "$total" ] || exit 1
fi

# Avisa o VPS que o teste passou (alerta TesteDeRestoreAtrasado).
if [ -n "${VPS_HOST:-}" ]; then
  ssh -i "$KEY" -o BatchMode=yes -o IdentitiesOnly=yes -o StrictHostKeyChecking=yes -o ConnectTimeout=20 "root@$VPS_HOST" drill "$NAME" </dev/null 2>/dev/null \
    || say "Aviso: o VPS não aceitou a confirmação (backup-serve.sh antigo?)"
fi
