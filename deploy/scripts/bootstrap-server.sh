#!/usr/bin/env bash
# ==============================================================================
# Bootstrap do servidor (Ubuntu, Hostinger KVM4) — rodar UMA vez como root:
#   NETLIFY_URL=https://meu-site.netlify.app LE_EMAIL=voce@email.com \
#     bash bootstrap-server.sh
# Instala k3s (Kubernetes), cert-manager, firewall, usuário de deploy e cria os
# segredos do cluster (gerados aleatoriamente, nunca vão para o git).
# Idempotente: pode ser reexecutado.
# ==============================================================================
set -euo pipefail

: "${LE_EMAIL:?Defina LE_EMAIL (e-mail para o Lets Encrypt)}"
: "${NETLIFY_URL:?Defina NETLIFY_URL (ex.: https://meu-site.netlify.app) — usado no CORS}"
DEPLOY_PUBKEY="${DEPLOY_PUBKEY:-}"           # chave pública SSH do GitHub Actions (opcional aqui)
SSH_PORT="${SSH_PORT:-22}"
CERT_MANAGER_VERSION="${CERT_MANAGER_VERSION:-v1.16.2}"
K3S_VERSION="${K3S_VERSION:-}"                # vazio = estável mais recente
APP_DIR=/opt/ecommerce

[ "$(id -u)" -eq 0 ] || { echo "Rode como root"; exit 1; }
export DEBIAN_FRONTEND=noninteractive

PUB_IP="${PUBLIC_IP:-$(curl -fsS https://api.ipify.org)}"
IP_DASH="${PUB_IP//./-}"
API_HOST="api.${IP_DASH}.sslip.io"
S3_HOST="s3.${IP_DASH}.sslip.io"
echo ">> IP público: $PUB_IP  | API: https://$API_HOST  | S3: https://$S3_HOST"

echo ">> Pacotes base + firewall + fail2ban"
apt-get update -y
apt-get install -y --no-install-recommends curl ca-certificates gettext-base ufw fail2ban unattended-upgrades jq
ufw --force reset >/dev/null
ufw default deny incoming; ufw default allow outgoing
ufw allow "${SSH_PORT}/tcp"; ufw allow 80/tcp; ufw allow 443/tcp
ufw allow 6443/tcp comment 'k3s API (restrinja ao seu IP se for usar kubectl remoto)' || true
ufw --force enable
systemctl enable --now fail2ban

echo ">> Swap de 2G (rede de segurança contra OOM)"
if ! swapon --show | grep -q .; then
  fallocate -l 2G /swapfile && chmod 600 /swapfile && mkswap /swapfile && swapon /swapfile
  grep -q /swapfile /etc/fstab || echo '/swapfile none swap sw 0 0' >> /etc/fstab
fi

echo ">> Usuário de deploy (sem senha, só chave SSH)"
id deploy >/dev/null 2>&1 || useradd -m -s /bin/bash deploy
install -d -m 700 -o deploy -g deploy /home/deploy/.ssh
touch /home/deploy/.ssh/authorized_keys; chmod 600 /home/deploy/.ssh/authorized_keys
chown deploy:deploy /home/deploy/.ssh/authorized_keys
if [ -n "$DEPLOY_PUBKEY" ] && ! grep -qF "$DEPLOY_PUBKEY" /home/deploy/.ssh/authorized_keys; then
  echo "$DEPLOY_PUBKEY" >> /home/deploy/.ssh/authorized_keys
fi
install -d -o deploy -g deploy "$APP_DIR"

echo ">> k3s (Kubernetes)"
if ! command -v k3s >/dev/null; then
  curl -sfL https://get.k3s.io | INSTALL_K3S_VERSION="$K3S_VERSION" \
    sh -s - server --write-kubeconfig-mode 640 --write-kubeconfig-group deploy \
    --secrets-encryption --kube-apiserver-arg=audit-log-path=/var/log/k3s-audit.log
fi
export KUBECONFIG=/etc/rancher/k3s/k3s.yaml
until kubectl get nodes 2>/dev/null | grep -q ' Ready'; do sleep 3; done
ln -sf /etc/rancher/k3s/k3s.yaml /home/deploy/.kubeconfig
grep -q KUBECONFIG /home/deploy/.bashrc || echo 'export KUBECONFIG=/etc/rancher/k3s/k3s.yaml' >> /home/deploy/.bashrc

echo ">> cert-manager $CERT_MANAGER_VERSION + ClusterIssuer Let's Encrypt"
kubectl apply -f "https://github.com/cert-manager/cert-manager/releases/download/${CERT_MANAGER_VERSION}/cert-manager.yaml"
kubectl -n cert-manager rollout status deploy/cert-manager-webhook --timeout=300s
cat <<YAML | kubectl apply -f -
apiVersion: cert-manager.io/v1
kind: ClusterIssuer
metadata: {name: letsencrypt-prod}
spec:
  acme:
    server: https://acme-v02.api.letsencrypt.org/directory
    email: ${LE_EMAIL}
    privateKeySecretRef: {name: letsencrypt-prod-key}
    solvers:
      - http01: {ingress: {ingressClassName: traefik}}
YAML

echo ">> Namespace, segredos e config do ambiente"
kubectl create namespace ecommerce --dry-run=client -o yaml | kubectl apply -f -
if ! kubectl -n ecommerce get secret ecommerce-secrets >/dev/null 2>&1; then
  rnd() { head -c 48 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c "${1:-32}"; }
  kubectl -n ecommerce create secret generic ecommerce-secrets \
    --from-literal=POSTGRES_ADMIN_PASSWORD="$(rnd 32)" \
    --from-literal=DATABASE_PASSWORD="$(rnd 32)" \
    --from-literal=REDIS_PASSWORD="$(rnd 32)" \
    --from-literal=RABBITMQ_PASSWORD="$(rnd 32)" \
    --from-literal=MINIO_ROOT_PASSWORD="$(rnd 32)" \
    --from-literal=JWT_SECRET="$(rnd 64)"
  echo "   segredos gerados."
else
  echo "   segredos já existem — mantidos."
fi
kubectl -n ecommerce create configmap ecommerce-env \
  --from-literal=CORS_ALLOWED_ORIGINS="${NETLIFY_URL%/}" \
  --from-literal=AWS_PUBLIC_ENDPOINT_URL="https://${S3_HOST}" \
  --from-literal=APP_SECURITY_BOOTSTRAP_ADMIN_EXPIRY_DAYS="${BOOTSTRAP_ADMIN_EXPIRY_DAYS:-45}" \
  --dry-run=client -o yaml | kubectl apply -f -
# O repositório é público; se tornar a imagem privada, crie o imagePullSecret 'ghcr' aqui.

# Sobe somente a infraestrutura (bancos, filas, storage). O backend vem pelo pipeline,
# depois do restore do backup — assim o Flyway não cria um schema vazio antes.
SRC="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
if [ -d "$SRC/k8s" ]; then
  rm -rf "$APP_DIR/k8s" && cp -r "$SRC/k8s" "$APP_DIR/k8s" && chown -R deploy:deploy "$APP_DIR/k8s"
  BASE_HOST="${IP_DASH}.sslip.io" kubectl kustomize "$APP_DIR/k8s/infra" | BASE_HOST="${IP_DASH}.sslip.io" envsubst '${BASE_HOST}' | kubectl apply -f -
  kubectl -n ecommerce rollout status statefulset/postgres --timeout=300s
else
  echo "AVISO: pasta deploy/k8s não encontrada ao lado do script; copie o diretório 'deploy' inteiro."
fi

cat > "$APP_DIR/host.env" <<ENV
API_HOST=${API_HOST}
S3_HOST=${S3_HOST}
BASE_HOST=${IP_DASH}.sslip.io
ENV
chown deploy:deploy "$APP_DIR/host.env"

echo ">> Endurecimento do SSH (somente chave) — só se já existir chave autorizada"
if [ -s /root/.ssh/authorized_keys ] || [ -s /home/deploy/.ssh/authorized_keys ]; then
  sed -i 's/^#\?PasswordAuthentication.*/PasswordAuthentication no/' /etc/ssh/sshd_config
  sed -i 's/^#\?PermitRootLogin.*/PermitRootLogin prohibit-password/' /etc/ssh/sshd_config
  systemctl reload ssh || systemctl reload sshd
else
  echo "   AVISO: nenhuma chave SSH cadastrada; login por senha mantido. Cadastre uma chave e reexecute."
fi

cat <<MSG

==============================================================================
Cluster pronto.
  API (após o 1º deploy):  https://${API_HOST}
  S3/mídias:               https://${S3_HOST}
Próximos passos:
  1. Restaurar o backup:   bash restore-backup.sh /caminho/ecommerce-test-env-20261203.tar
  2. Configurar os secrets do GitHub (ver deploy/README.md) e fazer push na main.
  3. Frontend no Netlify com NEXT_PUBLIC_API_URL=https://${API_HOST}
==============================================================================
MSG
