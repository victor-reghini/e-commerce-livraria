#!/usr/bin/env bash
# Restaura o backup inicial (tar) no cluster.
#   restore-backup.sh <arquivo.tar> [--inspect]
# --inspect apenas lista o conteúdo (faça isso primeiro).
# Detecta: dump SQL (.sql/.sql.gz), dump custom (.dump) e dados de objetos (MinIO).
set -euo pipefail
TAR="${1:?uso: restore-backup.sh <arquivo.tar> [--inspect]}"
export KUBECONFIG=/etc/rancher/k3s/k3s.yaml
NS=ecommerce
WORK="$(mktemp -d /var/tmp/restore.XXXXXX)"; trap 'rm -rf "$WORK"' EXIT

echo ">> Conteúdo do backup:"; tar -tf "$TAR" | head -80
[ "${2:-}" = "--inspect" ] && exit 0
tar -xf "$TAR" -C "$WORK" --no-same-owner --no-same-permissions

# Proteção contra path traversal / links maliciosos
if find "$WORK" -type l | grep -q .; then echo "Backup contém symlinks — abortando."; exit 1; fi

SQL="$(find "$WORK" -type f \( -name '*.sql' -o -name '*.sql.gz' -o -name '*.dump' -o -name '*.backup' \) | head -1 || true)"
[ -n "$SQL" ] || { echo "Nenhum dump de banco encontrado."; exit 1; }
echo ">> Dump de banco: $SQL"

kubectl -n $NS rollout status statefulset/postgres --timeout=300s
PG=postgres-0
ADMIN_PW="$(kubectl -n $NS get secret ecommerce-secrets -o jsonpath='{.data.POSTGRES_ADMIN_PASSWORD}' | base64 -d)"
psql_in() { kubectl -n $NS exec -i $PG -- env PGPASSWORD="$ADMIN_PW" "$@"; }

TABLES="$(psql_in psql -U postgres -d ecommerce_db -tAc "select count(*) from information_schema.tables where table_schema='public'")"
if [ "$TABLES" -gt 0 ] && [ "${FORCE:-0}" != 1 ]; then
  echo "O banco já tem $TABLES tabelas. Reexecute com FORCE=1 para SOBRESCREVER."; exit 1
fi
if [ "$TABLES" -gt 0 ]; then
  psql_in psql -U postgres -d postgres -c "DROP DATABASE ecommerce_db WITH (FORCE)"
  psql_in psql -U postgres -d postgres -c "CREATE DATABASE ecommerce_db OWNER ecommerce_user"
  psql_in psql -U postgres -d ecommerce_db -c 'CREATE EXTENSION IF NOT EXISTS "uuid-ossp"; CREATE EXTENSION IF NOT EXISTS pgcrypto;'
fi

# Restaura como superuser, mas com tudo pertencendo ao usuário da aplicação (não-superuser)
case "$SQL" in
  *.sql.gz) gunzip -c "$SQL" | psql_in psql -U postgres -d ecommerce_db -v ON_ERROR_STOP=0 -q ;;
  *.sql)    psql_in psql -U postgres -d ecommerce_db -v ON_ERROR_STOP=0 -q < "$SQL" ;;
  *)        psql_in pg_restore -U postgres -d ecommerce_db --no-owner --role=ecommerce_user --clean --if-exists < "$SQL" ;;
esac
# garante a propriedade das tabelas/sequências ao usuário da app (necessário p/ Flyway + FORCE RLS)
psql_in psql -U postgres -d ecommerce_db -q <<'SQL'
DO $$ DECLARE r record; BEGIN
  FOR r IN SELECT tablename FROM pg_tables WHERE schemaname='public' LOOP
    EXECUTE format('ALTER TABLE public.%I OWNER TO ecommerce_user', r.tablename); END LOOP;
  FOR r IN SELECT sequencename FROM pg_sequences WHERE schemaname='public' LOOP
    EXECUTE format('ALTER SEQUENCE public.%I OWNER TO ecommerce_user', r.sequencename); END LOOP;
END $$;
SQL
echo ">> Banco restaurado. Tabelas: $(psql_in psql -U postgres -d ecommerce_db -tAc "select count(*) from information_schema.tables where table_schema='public'")"

# Objetos (imagens/e-books): diretório com buckets ecommerce-media / ecommerce-ebooks
OBJ="$(find "$WORK" -type d \( -name ecommerce-media -o -name ecommerce-ebooks \) | head -1 || true)"
if [ -n "$OBJ" ]; then
  OBJ="$(dirname "$OBJ")"
  echo ">> Objetos encontrados em $OBJ — enviando ao MinIO"
  MPW="$(kubectl -n $NS get secret ecommerce-secrets -o jsonpath='{.data.MINIO_ROOT_PASSWORD}' | base64 -d)"
  kubectl -n $NS delete pod mc-restore --ignore-not-found
  kubectl -n $NS run mc-restore --image=pgsty/mc:latest --restart=Never --command -- sleep 3600
  kubectl -n $NS wait --for=condition=Ready pod/mc-restore --timeout=120s
  kubectl -n $NS cp "$OBJ" mc-restore:/tmp/objs
  kubectl -n $NS exec mc-restore -- sh -c "mc alias set m http://minio:9000 minio_admin '$MPW' && for b in ecommerce-media ecommerce-ebooks; do [ -d /tmp/objs/\$b ] && mc mb --ignore-existing m/\$b && mc cp --recursive /tmp/objs/\$b/ m/\$b/; done"
  kubectl -n $NS delete pod mc-restore
else
  echo ">> Nenhum diretório de objetos (ecommerce-media/ecommerce-ebooks) no backup — pulando MinIO."
fi
echo ">> Restore concluído."
