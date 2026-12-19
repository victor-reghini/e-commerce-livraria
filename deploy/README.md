# Deploy em Kubernetes (k3s) + CI/CD

> 📘 **Operação e manutenção no dia a dia (logs, escala, rollback, backup/restore, certificados, segredos, solução de problemas): [`docs/ADMIN.md`](docs/ADMIN.md).**

## Arquitetura
- **k3s** (Kubernetes) em um único nó: Traefik (ingress) + cert-manager (HTTPS Let's Encrypt).
- **Sem domínio**: usa `sslip.io` (DNS gratuito que resolve para o IP). Ex.: IP `189.11.187.240` →
  `https://api.189-11-187-240.sslip.io` (API) e `https://s3.189-11-187-240.sslip.io` (mídias).
- **Frontend no Netlify** (HTTPS, grátis). A API precisa de HTTPS válido, senão o navegador bloqueia (mixed content) — por isso o sslip.io + Let's Encrypt.
- Backend: 2–5 réplicas (HPA por CPU), `maxUnavailable: 0`, readiness/liveness/startup probes, `preStop`, graceful shutdown, PodDisruptionBudget.
- Postgres/Redis/RabbitMQ/MinIO: StatefulSets com volume persistente. O app usa um usuário **não-superuser** no Postgres (senão o RLS é ignorado).
- NetworkPolicies: só o backend fala com os bancos.

## Limites honestos de disponibilidade
- **Deploys sem downtime: sim** (rolling update + probes + rollback automático).
- **100% de disponibilidade: não com um servidor só.** Reboot do VPS, falha do host ou do disco derrubam tudo, e Postgres/Redis/RabbitMQ/MinIO são instância única. Para HA real: 3 nós (k3s HA), Postgres com réplica (CloudNativePG) e storage replicado — ou migrar para um serviço gerenciado (`deploy/aws-migration`).
- **Migrations precisam ser compatíveis com a versão anterior** (durante o rolling update, versões nova e antiga rodam juntas): adicione colunas/tabelas primeiro; só remova/renomeie em um deploy posterior.

## Passo a passo
1. **Copie a pasta `deploy` e o backup ao servidor e rode o bootstrap** (como root). Ele instala o k3s e sobe só os bancos/filas/storage:
   ```bash
   scp -r deploy ecommerce-test-env-20261203.tar root@189.11.187.240:/root/
   ssh root@189.11.187.240
   NETLIFY_URL=https://SEU-SITE.netlify.app LE_EMAIL=voce@email.com bash /root/deploy/scripts/bootstrap-server.sh
   ```
2. **Inspecione e restaure o backup** (antes do 1º deploy do backend):
   ```bash
   bash /root/deploy/scripts/restore-backup.sh /root/ecommerce-test-env-20261203.tar --inspect
   bash /root/deploy/scripts/restore-backup.sh /root/ecommerce-test-env-20261203.tar
   ```
3. **Chave de deploy** (na sua máquina): `ssh-keygen -t ed25519 -f deploy_key -N ""`; coloque `deploy_key.pub` em `/home/deploy/.ssh/authorized_keys` no servidor. Pegue a host key: `ssh-keyscan -t ed25519 189.11.187.240`.
4. **Secrets do GitHub** (Settings → Secrets → Actions, e crie o *Environment* `production` com *required reviewers*):
   `VPS_HOST`, `VPS_USERNAME` (=`deploy`), `VPS_SSH_KEY` (conteúdo de `deploy_key`), `VPS_KNOWN_HOSTS` (saída do ssh-keyscan), `VPS_PORT` (opcional).
   Faça push na `main` → CI roda → deploy.
5. **Netlify**: importe o repositório do frontend, copie `deploy/netlify/netlify.toml` para a raiz dele e defina `NEXT_PUBLIC_API_URL` e `NEXT_PUBLIC_DEFAULT_TENANT_ID`. Depois ajuste `CORS_ALLOWED_ORIGINS` se a URL do Netlify mudar:
   `kubectl -n ecommerce create configmap ecommerce-env --from-literal=CORS_ALLOWED_ORIGINS=https://... --from-literal=AWS_PUBLIC_ENDPOINT_URL=https://s3.<ip>.sslip.io --dry-run=client -o yaml | kubectl apply -f - && kubectl -n ecommerce rollout restart deploy/backend`

## Gates do pipeline (qualquer falha bloqueia o deploy)
Testes + build · boot real contra Postgres/Redis/RabbitMQ (valida Flyway e `ddl-auto: validate`) · migrations antigas imutáveis (PR) · Gitleaks · CodeQL · Trivy (dependências, IaC e imagem; HIGH/CRITICAL) · Hadolint · kubeconform · imagem assinada com cosign e **assinatura verificada antes do deploy** · deploy por digest · smoke test + rollback automático.

## Monitoramento e endpoints administrativos
Painel central de operações (`painel.<domínio>`), gestão do cluster (Headlamp, `k8s.<domínio>`), Grafana, Prometheus, Loki, RabbitMQ, console do MinIO e `/documentation`: ver `docs/ADMIN.md` §2.1 e §2.2. As credenciais são geradas no servidor por `scripts/bootstrap-monitoring.sh` (rodar uma vez após o bootstrap).

## Backup
`scripts/backup-cluster.sh` (agendamento e cópia para fora do servidor: ver `docs/ADMIN.md` §7). **O cron não vem ativado.**

## Rollback manual
Actions → "CD - Deploy" → Run workflow com o SHA anterior; ou `kubectl -n ecommerce rollout undo deploy/backend`.
