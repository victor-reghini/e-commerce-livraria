#!/usr/bin/env bash
# ==============================================================================
# Central de credenciais da plataforma (rodar NO SERVIDOR, como root).
#
#   credentials.sh list                 tabela: sistema, usuário, onde é usado (SEM senhas)
#   credentials.sh show [nome|all]      mostra as senhas/tokens no terminal
#   credentials.sh export-csv           CSV para importar no gerenciador de senhas (stdout)
#   credentials.sh rotate <nome> [-y]   gera nova senha/token e aplica onde precisa
#
# Nomes: admin  grafana  headlamp  postgres-admin  postgres-app  redis  rabbitmq  minio  jwt
#
# Nada é gravado em disco por este script (exceto /root/admin-credentials.txt, que já existia).
# Para guardar tudo num gerenciador de senhas SEM deixar arquivo no servidor:
#   ssh root@SERVIDOR /opt/ecommerce/scripts/credentials.sh export-csv > credenciais.csv   # (no seu computador)
#   ... importe no gerenciador e APAGUE o credenciais.csv
# ==============================================================================
set -euo pipefail
export KUBECONFIG=/etc/rancher/k3s/k3s.yaml
CRED=/root/admin-credentials.txt
NS=ecommerce
SCRIPTS="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
[ -f /opt/ecommerce/host.env ] && { set -a; . /opt/ecommerce/host.env; set +a; }
: "${BASE_HOST:?BASE_HOST não definido em /opt/ecommerce/host.env}"

rnd() { head -c 96 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c "${1:-32}"; }
sget() { kubectl -n "$NS" get secret ecommerce-secrets -o "jsonpath={.data.$1}" | base64 -d; }
sset() { kubectl -n "$NS" patch secret ecommerce-secrets -p "{\"stringData\":{\"$1\":\"$2\"}}" >/dev/null; }
cget() { [ -f "$CRED" ] && sed -n "s/^$1=//p" "$CRED" | head -1 || true; }
htoken() { kubectl -n monitoring get secret headlamp-operator-token -o jsonpath='{.data.token}' 2>/dev/null | base64 -d; }
restart_wait() { kubectl -n "$1" rollout restart "$2" >/dev/null; kubectl -n "$1" rollout status "$2" --timeout=300s >/dev/null; }

# nome | rótulo | URL | usuário | função que devolve a senha
ITEMS=(
 "admin|Painéis protegidos por senha única (painel, Prometheus, Loki, RabbitMQ, MinIO, /documentation)|https://painel.${BASE_HOST}|$(cget ADMIN_USER)|cget ADMIN_PASSWORD"
 "grafana|Grafana|https://grafana.${BASE_HOST}|admin|cget GRAFANA_PASSWORD"
 "headlamp|Gestão do cluster (Headlamp) — TOKEN de login|https://k8s.${BASE_HOST}|(token)|htoken"
 "rabbitmq|RabbitMQ — login do console (após a senha única)|https://rabbitmq.${BASE_HOST}|rabbit_user|sget RABBITMQ_PASSWORD"
 "minio|MinIO — login do console (após a senha única)|https://minio.${BASE_HOST}|minio_admin|sget MINIO_ROOT_PASSWORD"
 "postgres-admin|PostgreSQL superusuário (ver todos os dados; só por túnel SSH)|localhost:5433|postgres|sget POSTGRES_ADMIN_PASSWORD"
 "postgres-app|PostgreSQL usuário da aplicação (sujeito ao RLS)|localhost:5433|ecommerce_user|sget DATABASE_PASSWORD"
 "redis|Redis (só por túnel SSH)|localhost:6379|(sem usuário)|sget REDIS_PASSWORD"
 "jwt|JWT_SECRET da API (assina os tokens de login; não é senha de ninguém)|-|-|sget JWT_SECRET"
)

field() { echo "$1" | cut -d'|' -f"$2"; }

cmd_list() {
  printf '%-15s %-26s %s\n' NOME USUÁRIO ONDE
  for it in "${ITEMS[@]}"; do printf '%-15s %-26s %s\n' "$(field "$it" 1)" "$(field "$it" 4)" "$(field "$it" 2) — $(field "$it" 3)"; done
  cat <<'MSG'

Outros acessos que NÃO ficam no servidor (guarde no seu gerenciador de senhas):
  - GitHub Actions: secrets VPS_HOST, VPS_USERNAME, VPS_SSH_KEY, VPS_KNOWN_HOSTS (Settings → Secrets)
  - Gestor de projetos: token pessoal (Perfil → Token de API), para criar atividades por API
  - SSH do servidor: sua chave privada (a senha do root está desativada)
MSG
}

cmd_show() {
  local want="${1:-all}" found=0
  for it in "${ITEMS[@]}"; do
    local n; n="$(field "$it" 1)"
    [ "$want" = all ] || [ "$want" = "$n" ] || continue
    found=1
    printf '%-15s usuário=%-12s senha/token=%s\n' "$n" "$(field "$it" 4)" "$($(field "$it" 5))"
  done
  [ "$found" = 1 ] || { echo "nome desconhecido: $want (use: list)" >&2; exit 1; }
}

csv() { local s="${1//\"/\"\"}"; printf '"%s"' "$s"; }
cmd_export_csv() {   # formato de importação do Bitwarden (o 1Password e outros também leem)
  echo 'folder,favorite,type,name,notes,fields,reprompt,login_uri,login_username,login_password,login_totp'
  for it in "${ITEMS[@]}"; do
    local n url user pw; n="$(field "$it" 1)"; url="$(field "$it" 3)"; user="$(field "$it" 4)"; pw="$($(field "$it" 5))"
    case "$url" in http*) ;; *) url="";; esac
    printf 'Livraria Produção,,login,%s,%s,,0,%s,%s,%s,\n' "$(csv "Livraria - $n")" "$(csv "$(field "$it" 2)")" "$(csv "$url")" "$(csv "$user")" "$(csv "$pw")"
  done
}

confirm() { [ "${YES:-0}" = 1 ] && return 0; read -r -p "$1 [digite SIM] " a; [ "$a" = SIM ]; }

cmd_rotate() {
  local n="${1:?uso: rotate <nome>}"; local NEW; NEW="$(rnd 32)"
  case "$n" in
    admin)   confirm "Trocar a senha única dos painéis (e a do Grafana)?" || exit 1
             ROTATE=1 bash "$SCRIPTS/bootstrap-monitoring.sh" >/dev/null; echo "ok: nova senha em $CRED (use: show admin)";;
    grafana) sed -i "s/^GRAFANA_PASSWORD=.*/GRAFANA_PASSWORD=$NEW/" "$CRED"
             bash "$SCRIPTS/bootstrap-monitoring.sh" >/dev/null; echo "ok: senha do Grafana trocada (use: show grafana)";;
    headlamp) # O token é um JWT ligado ao UID da ServiceAccount: só recriar o Secret gera o MESMO token.
             # Para revogar de verdade, recria a ServiceAccount (os RoleBindings são por nome e continuam valendo).
             kubectl -n monitoring delete secret headlamp-operator-token >/dev/null
             kubectl -n monitoring delete serviceaccount headlamp-operator >/dev/null
             kubectl -n monitoring create serviceaccount headlamp-operator >/dev/null
             kubectl apply -f - >/dev/null <<YAML
apiVersion: v1
kind: Secret
metadata:
  name: headlamp-operator-token
  namespace: monitoring
  annotations: {kubernetes.io/service-account.name: headlamp-operator}
type: kubernetes.io/service-account-token
YAML
             for i in $(seq 1 20); do [ -n "$(htoken)" ] && break; sleep 1; done
             echo "ok: token antigo revogado; novo token: use 'show headlamp'";;
    postgres-app)  local pw; pw="$(sget POSTGRES_ADMIN_PASSWORD)"
             kubectl -n $NS exec postgres-0 -- env PGPASSWORD="$pw" psql -U postgres -v ON_ERROR_STOP=1 -c "ALTER ROLE ecommerce_user PASSWORD '$NEW'" >/dev/null
             sset DATABASE_PASSWORD "$NEW"; restart_wait $NS deploy/backend; echo "ok: senha do usuário da aplicação trocada e backend reiniciado";;
    postgres-admin) local pw; pw="$(sget POSTGRES_ADMIN_PASSWORD)"
             kubectl -n $NS exec postgres-0 -- env PGPASSWORD="$pw" psql -U postgres -v ON_ERROR_STOP=1 -c "ALTER ROLE postgres PASSWORD '$NEW'" >/dev/null
             sset POSTGRES_ADMIN_PASSWORD "$NEW"; echo "ok: senha do superusuário trocada (backup/restore leem do Secret)";;
    rabbitmq) kubectl -n $NS exec rabbitmq-0 -- rabbitmqctl change_password rabbit_user "$NEW" >/dev/null
             sset RABBITMQ_PASSWORD "$NEW"; restart_wait $NS deploy/backend; echo "ok: senha do RabbitMQ trocada e backend reiniciado";;
    redis)   confirm "Redis será reiniciado (cache/sessões em memória podem ser perdidos; segundos de erro)." || exit 1
             sset REDIS_PASSWORD "$NEW"; restart_wait $NS statefulset/redis; restart_wait $NS deploy/backend; echo "ok: senha do Redis trocada";;
    minio)   confirm "MinIO e backend serão reiniciados (mídias ficam indisponíveis por segundos)." || exit 1
             sset MINIO_ROOT_PASSWORD "$NEW"; restart_wait $NS statefulset/minio; restart_wait $NS deploy/backend; echo "ok: senha do MinIO trocada";;
    jwt)     confirm "TODOS os usuários serão deslogados." || exit 1
             sset JWT_SECRET "$(rnd 64)"; restart_wait $NS deploy/backend; echo "ok: JWT_SECRET trocado";;
    *) echo "nome desconhecido: $n" >&2; exit 1;;
  esac
}

case "${1:-list}" in
  list) cmd_list;;
  show) shift; cmd_show "${1:-all}";;
  export-csv) cmd_export_csv;;
  rotate) shift; [ "${2:-}" = "-y" ] && YES=1; cmd_rotate "$@";;
  *) sed -n '2,15p' "$0"; exit 1;;
esac
