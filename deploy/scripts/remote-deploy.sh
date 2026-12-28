#!/usr/bin/env bash
# Executado no servidor pelo pipeline (como usuário 'deploy'):
#   remote-deploy.sh ghcr.io/org/imagem@sha256:... [commit]
# Aplica os manifests, troca a imagem com rolling update, valida e faz
# ROLLBACK automático se o rollout ou o smoke test falharem.
set -euo pipefail
IMAGE="${1:?uso: remote-deploy.sh <imagem@digest> [commit]}"
COMMIT="${2:-}"
APP_DIR=/opt/ecommerce
export KUBECONFIG=/etc/rancher/k3s/k3s.yaml
NS=ecommerce
set -a; . "$APP_DIR/host.env"; set +a

cd "$APP_DIR/k8s"
PREV="$(kubectl -n $NS get deploy backend -o jsonpath='{.spec.template.spec.containers[0].image}' 2>/dev/null || true)"
echo ">> imagem anterior: ${PREV:-<nenhuma>}"
echo ">> nova imagem:     $IMAGE"

# Renderiza os manifests já com a imagem nova (um único apply => um único rollout,
# nunca passa por ':latest'). O Job minio-init é imutável, então é recriado.
kubectl -n $NS delete job minio-init --ignore-not-found >/dev/null
# ConfigMaps que o processo só lê na partida: se mudarem, reinicia o workload (ver abaixo).
cfg_hash() { kubectl -n "$1" get configmap "$2" -o jsonpath='{.data}' 2>/dev/null | sha256sum | cut -c1-16; }
H_PROM="$(cfg_hash monitoring prometheus-config)"
H_NGX="$(cfg_hash monitoring portal-nginx)"
H_BB="$(cfg_hash monitoring blackbox-config)"
H_RULES="$(cfg_hash monitoring prometheus-rules)"
# O Alertmanager monta o Secret alertmanager-config; sem ele o pod não sobe. Cria um receptor vazio se ainda
# não existir (o destino real — Telegram — é configurado depois por scripts/alerts-setup.sh e nunca é sobrescrito aqui).
if ! kubectl -n monitoring get secret alertmanager-config >/dev/null 2>&1; then
  kubectl create namespace monitoring --dry-run=client -o yaml | kubectl apply -f - >/dev/null
  kubectl -n monitoring create secret generic alertmanager-config --from-literal=alertmanager.yml='route: {receiver: nenhum}
receivers: [{name: nenhum}]'
fi
kubectl kustomize . \
  | envsubst '${API_HOST} ${S3_HOST} ${BASE_HOST}' \
  | sed -E "s#image: ghcr\.io/[^[:space:]]+backend:latest#image: ${IMAGE}#" \
  | kubectl apply -f -

# Monitoramento: reinicia só o que teve a configuração alterada (falha aqui não bloqueia o deploy).
restart_if_changed() { # <hash-antigo> <namespace> <configmap> <tipo/nome>
  [ "$1" = "$(cfg_hash "$2" "$3")" ] || { echo ">> config $3 mudou: reiniciando $4"; kubectl -n "$2" rollout restart "$4" || true; }
}
restart_if_changed "$H_PROM" monitoring prometheus-config statefulset/prometheus
restart_if_changed "$H_RULES" monitoring prometheus-rules statefulset/prometheus
restart_if_changed "$H_NGX" monitoring portal-nginx deployment/portal
restart_if_changed "$H_BB" monitoring blackbox-config deployment/blackbox-exporter

rollback() {
  if [ -z "$PREV" ]; then
    echo "!! Falha no primeiro deploy (não há versão anterior para voltar). Investigue: kubectl -n $NS describe pods -l app=backend"
    exit 1
  fi
  echo "!! Falha — executando rollback para $PREV"
  kubectl -n $NS rollout undo deploy/backend || true
  kubectl -n $NS rollout status deploy/backend --timeout=300s || true
  exit 1
}

kubectl -n $NS rollout status deploy/backend --timeout=420s || rollback

echo ">> smoke test em https://${API_HOST}/actuator/health/readiness"
ok=0
for i in $(seq 1 60); do   # até 5 min (no 1º deploy o certificado Let's Encrypt leva ~1 min)
  if curl -fsS --max-time 5 "https://${API_HOST}/actuator/health/readiness" | grep -q UP; then ok=1; break; fi
  sleep 5
done
[ "$ok" = 1 ] || rollback
# Mostrado no painel de operações. Só depois de aprovado: num rollback, continua valendo o commit anterior.
if [ -n "$COMMIT" ]; then
  kubectl -n $NS annotate deploy/backend --overwrite "livraria/commit=$COMMIT" "livraria/deployed-at=$(date -u +%FT%TZ)" || true
fi
echo ">> Deploy concluído."
kubectl -n $NS get pods -l app=backend
