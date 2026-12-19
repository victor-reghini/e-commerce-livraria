#!/usr/bin/env bash
# ==============================================================================
# Cria as credenciais dos endpoints administrativos (rodar NO SERVIDOR, como root).
# Idempotente: se já existirem, mantém (use ROTATE=1 para gerar novas).
#
#   - Grafana:  usuário admin  (Secret grafana-admin, namespace monitoring)
#   - BasicAuth do Traefik para Prometheus, Loki, RabbitMQ, console do MinIO e
#     /documentation + /actuator/prometheus do backend (Secret admin-basic-auth, nos
#     namespaces monitoring e ecommerce)
# As senhas são gravadas em /root/admin-credentials.txt (modo 600). Nada vai para o git.
# ==============================================================================
set -euo pipefail
export KUBECONFIG=/etc/rancher/k3s/k3s.yaml
CRED=/root/admin-credentials.txt
rnd() { head -c 48 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c "${1:-24}"; }

[ -f /opt/ecommerce/host.env ] && { set -a; . /opt/ecommerce/host.env; set +a; }
: "${BASE_HOST:?BASE_HOST não definido em /opt/ecommerce/host.env}"

kubectl create namespace monitoring --dry-run=client -o yaml | kubectl apply -f -

if [ -f "$CRED" ] && [ "${ROTATE:-0}" != 1 ]; then
  echo "Credenciais já existem em $CRED (use ROTATE=1 para trocar). Recriando apenas os Secrets."
  . "$CRED"
else
  ADMIN_USER=admin
  ADMIN_PASSWORD="$(rnd 24)"
  GRAFANA_PASSWORD="$(rnd 24)"
  umask 077
  cat > "$CRED" <<CREDS
# Credenciais administrativas — gerado em $(date -u +%FT%TZ). Mantenha este arquivo privado.
ADMIN_USER=$ADMIN_USER
ADMIN_PASSWORD=$ADMIN_PASSWORD
GRAFANA_PASSWORD=$GRAFANA_PASSWORD
CREDS
fi

HASH="$(openssl passwd -apr1 "$ADMIN_PASSWORD")"
for ns in monitoring ecommerce; do
  kubectl create namespace "$ns" --dry-run=client -o yaml | kubectl apply -f - >/dev/null
  kubectl -n "$ns" create secret generic admin-basic-auth --from-literal=users="${ADMIN_USER}:${HASH}" \
    --dry-run=client -o yaml | kubectl apply -f -
done
kubectl -n monitoring create secret generic grafana-admin --from-literal=password="$GRAFANA_PASSWORD" \
  --dry-run=client -o yaml | kubectl apply -f -

# O Grafana só lê GF_SECURITY_ADMIN_PASSWORD na 1ª criação do banco dele: para a senha do Secret
# valer de fato (e para a rotação funcionar), sincroniza pelo CLI quando o pod já existe.
if kubectl -n monitoring get pod grafana-0 >/dev/null 2>&1; then
  kubectl -n monitoring wait --for=condition=ready pod/grafana-0 --timeout=120s >/dev/null 2>&1 || true
  kubectl -n monitoring exec grafana-0 -- grafana cli admin reset-admin-password "$GRAFANA_PASSWORD" >/dev/null 2>&1 \
    && echo "Senha do Grafana sincronizada." || echo "AVISO: não consegui sincronizar a senha do Grafana (pod fora do ar?)."
fi

cat <<MSG

Pronto. Credenciais em $CRED (somente root). Para ler:
    cat $CRED
Endpoints (HTTPS):
    https://grafana.${BASE_HOST}        (login: admin / GRAFANA_PASSWORD)
    https://painel.${BASE_HOST}         (BasicAuth) — painel central de todos os módulos
    https://k8s.${BASE_HOST}            (login por token do Headlamp, após o 1º deploy:
        kubectl -n monitoring get secret headlamp-operator-token -o jsonpath='{.data.token}' | base64 -d)
    https://prometheus.${BASE_HOST}     (BasicAuth: ADMIN_USER / ADMIN_PASSWORD)
    https://loki.${BASE_HOST}           (BasicAuth)
    https://rabbitmq.${BASE_HOST}       (BasicAuth + login do RabbitMQ: rabbit_user)
    https://minio.${BASE_HOST}          (BasicAuth + login do MinIO: minio_admin)
    https://${API_HOST:-api.${BASE_HOST}}/documentation  e  /actuator/prometheus  (BasicAuth)
MSG
