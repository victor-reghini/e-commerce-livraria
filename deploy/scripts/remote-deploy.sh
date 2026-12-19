#!/usr/bin/env bash
# Executado no servidor pelo pipeline (como usuário 'deploy'):
#   remote-deploy.sh ghcr.io/org/imagem@sha256:...
# Aplica os manifests, troca a imagem com rolling update, valida e faz
# ROLLBACK automático se o rollout ou o smoke test falharem.
set -euo pipefail
IMAGE="${1:?uso: remote-deploy.sh <imagem@digest>}"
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
kubectl kustomize . \
  | envsubst '${API_HOST} ${S3_HOST} ${BASE_HOST}' \
  | sed -E "s#image: ghcr\.io/[^[:space:]]+backend:latest#image: ${IMAGE}#" \
  | kubectl apply -f -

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
echo ">> Deploy concluído."
kubectl -n $NS get pods -l app=backend
