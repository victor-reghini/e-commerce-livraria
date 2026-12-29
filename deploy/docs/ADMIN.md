# Guia do administrador — Kubernetes (k3s)

Manual de operação e manutenção do ambiente de produção. Para o passo a passo de instalação inicial,
veja [`../README.md`](../README.md). Aqui está o que você precisa no dia a dia.

> **Convenção:** todos os comandos `kubectl` abaixo rodam **no servidor** (`ssh root@189.11.187.240`
> ou `ssh deploy@189.11.187.240`) com `export KUBECONFIG=/etc/rancher/k3s/k3s.yaml`.
> O usuário `deploy` já tem acesso de leitura ao kubeconfig.

---

## 1. Visão geral

```
Internet ─► Traefik (k3s, :80/:443, TLS Let's Encrypt via cert-manager)
              ├─ api.<IP>.sslip.io  ─► Service backend ─► Pods backend (2–5, Spring Boot)
              └─ s3.<IP>.sslip.io   ─► Service minio    ─► MinIO (imagens públicas / e-books privados)

Pods backend ─► postgres (StatefulSet) · redis · rabbitmq · minio     (rede interna, NetworkPolicies)

Frontend (Next.js) ─► Netlify, chama a API por HTTPS
```

| Item | Valor |
|---|---|
| Servidor | VPS Hostinger KVM4 (Ubuntu 24.04, 4 vCPU, 16 GB RAM, 193 GB disco) — IP `189.11.187.240` |
| Kubernetes | k3s, **nó único** (control-plane + worker), namespace `ecommerce` |
| API | `https://api.189-11-187-240.sslip.io` (`sslip.io` resolve o IP embutido no nome; não há domínio próprio) |
| Mídias | `https://s3.189-11-187-240.sslip.io` |
| Monitoramento / admin | ver §2.1 (`grafana.`, `prometheus.`, `loki.`, `rabbitmq.`, `minio.` + mesmo domínio) |
| Frontend | `https://ecommerce-livraria.netlify.app` (repositório `e-commerce-livraria-frontend`) |
| Imagem do backend | `ghcr.io/victor-reghini/e-commerce-livraria-backend@sha256:…` (assinada com cosign) |
| Dados | volumes `local-path` em `/var/lib/rancher/k3s/storage/` (Postgres 30 Gi, MinIO 20 Gi, RabbitMQ 5 Gi, Redis 2 Gi) |

### Onde está cada coisa

| O quê | Onde |
|---|---|
| Manifests (fonte da verdade) | repositório, pasta `deploy/k8s/` (`infra/` = bancos/filas; `app/` = backend + ingress) |
| Cópia usada no deploy | `/opt/ecommerce/k8s/` no servidor (sobrescrita a cada deploy; **não edite lá**) |
| Hosts (API, S3, `BASE_HOST`) | `/opt/ecommerce/host.env` |
| Senhas e chaves | Secret `ecommerce-secrets` (namespace `ecommerce`) — **nunca no git** |
| Config de ambiente (CORS, URL pública do S3) | ConfigMap `ecommerce-env` |
| Credenciais de administração (Grafana, BasicAuth) | `/root/admin-credentials.txt` + Secrets `grafana-admin`, `admin-basic-auth` |
| Scripts | `deploy/scripts/` (repo) e `/opt/ecommerce/scripts/` (servidor) |
| Backups | `/var/backups/ecommerce/<data>/` |
| Chave SSH de deploy (CI) | usuário `deploy`, `~/.ssh/authorized_keys`; privada nos secrets do GitHub |

> **Regra de ouro:** mudanças de configuração entram por **pull request** e saem pelo pipeline. Ajustes
> manuais com `kubectl edit/patch` são sobrescritos no próximo deploy e criam divergência entre o
> repositório e o cluster. Use-os só em emergência e depois leve a mudança para o repositório.

---

## 2. Acesso

- **SSH somente por chave** (senha desativada; root só com chave). Para dar acesso a outra pessoa:
  ```bash
  echo 'ssh-ed25519 AAAA… fulano' >> /root/.ssh/authorized_keys
  ```
  Para remover alguém, apague a linha correspondente.
- **Firewall (ufw):** abertas 22, 80, 443 e 6443 (API do Kubernetes). Se não for usar `kubectl` remoto,
  feche a 6443: `ufw delete allow 6443/tcp`.
- `fail2ban` está ativo contra força bruta no SSH. Atualizações de segurança do Ubuntu são automáticas
  (`unattended-upgrades`); **o servidor pode precisar reiniciar** depois de atualizações de kernel
  (ver §9).

## 2.1 Endpoints administrativos (monitoramento, logs, mensageria, objetos)

Equivalem aos serviços "locais" da seção 5 do `README.md` (portas do Docker Compose), agora por HTTPS.
`<BASE>` = `189-11-187-240.sslip.io`.

| Serviço | URL em produção | Autenticação |
|---|---|---|
| **Painel de Operações** (todos os módulos + status ao vivo) | `https://painel.<BASE>` | BasicAuth |
| **Gestão do cluster** (Headlamp: pods, logs, restart, scale) | `https://k8s.<BASE>` | login por **token** (ver §2.2) |
| Grafana (logs + métricas) | `https://grafana.<BASE>` | login do Grafana (`admin`) |
| Prometheus | `https://prometheus.<BASE>` | BasicAuth |
| Loki (API de logs) | `https://loki.<BASE>` | BasicAuth |
| RabbitMQ Management | `https://rabbitmq.<BASE>` | BasicAuth **+** login do RabbitMQ (`rabbit_user`) |
| MinIO Console | `https://minio.<BASE>` | BasicAuth **+** login do MinIO (`minio_admin`) |
| Documentação viva + UML | `https://api.<BASE>/documentation` | BasicAuth |
| Métricas brutas (Actuator) | `https://api.<BASE>/actuator/prometheus` (e `/actuator/metrics`, `/actuator/info`) | BasicAuth |
| Swagger UI / OpenAPI | `https://api.<BASE>/swagger-ui.html`, `/v3/api-docs` | **públicos** |
| PostgreSQL e Redis | sem URL pública | túnel SSH (ver abaixo) |

**Credenciais** ficam em `/root/admin-credentials.txt` (modo 600) no servidor — nunca no git:

```bash
ssh root@189.11.187.240 cat /root/admin-credentials.txt
# ADMIN_USER / ADMIN_PASSWORD  -> BasicAuth (Prometheus, Loki, RabbitMQ, MinIO, /documentation, /actuator/prometheus)
# GRAFANA_PASSWORD             -> usuário admin do Grafana
```

As senhas do RabbitMQ, MinIO e Postgres estão no Secret `ecommerce-secrets` (§6).
Para ver/gerar/trocar qualquer senha ou token use a **central de credenciais** (§2.3):
`/opt/ecommerce/scripts/credentials.sh list | show | export-csv | rotate <nome>`.

**Como é montado:** namespace `monitoring` com Prometheus (retenção 35 dias), Loki (7 dias), Promtail
(DaemonSet que lê os logs dos pods) e Grafana, usando as configs de `docker/` adaptadas. O Prometheus
descobre os pods do backend automaticamente (`app=backend`). O Traefik protege com BasicAuth o que não tem
login próprio (Middleware `admin-auth`). O namespace `monitoring` é *privileged* só porque o Promtail lê
`/var/log/pods` (hostPath); o namespace da aplicação continua `baseline`.

**Postgres / Redis por túnel SSH** (nenhuma porta é aberta no firewall):

```bash
# PostgreSQL → localhost:5433  (use o usuário "postgres" para ver os dados: o usuário da app está sujeito ao RLS)
ssh -L 5433:127.0.0.1:5433 root@189.11.187.240 'KUBECONFIG=/etc/rancher/k3s/k3s.yaml kubectl -n ecommerce port-forward svc/postgres 5433:5432'
# Redis → localhost:6379
ssh -L 6379:127.0.0.1:6379 root@189.11.187.240 'KUBECONFIG=/etc/rancher/k3s/k3s.yaml kubectl -n ecommerce port-forward svc/redis 6379:6379'
```

**Logs no Grafana:** Explore → Loki → `{namespace="ecommerce", app="backend"}` (filtre por `pod`, `container`).
O dashboard "Livraria Multi-Tenant - Visão Geral & Logs" já vem provisionado. Alertas ainda **não** estão
configurados (veja §11).

---

## 2.2 Painel de Operações e gestão do cluster

**Painel (`https://painel.<BASE>`)** é a página central: um cartão por módulo (frontend, API, backend, PostgreSQL,
Redis, RabbitMQ, MinIO, Grafana, Prometheus, Loki, cluster) com **status ao vivo** (verde/vermelho) e atalhos
para a ferramenta certa de cada intervenção, mais um guia rápido ("preciso reiniciar / escalar / ver logs…").
Mostra também:

- **Disponibilidade** de cada módulo em 24 h e 30 dias, com uma barra por dia (horário de Brasília). O histórico começou em
  19/12/2026; até completar 30 dias, o painel mostra desde quando há dados. Se o servidor inteiro cair, as sondas param junto e
  esse tempo **não** entra na conta: quem percebe é o vigia externo (§12.4).
- **Servidor, backup e versão:** commit publicado e quando, disco, memória, último backup, última cópia externa, último teste de
  restauração e o certificado que vence primeiro. O cartão fica vermelho nos mesmos limites dos alertas (§12). O commit aparece a
  partir do primeiro deploy feito com esta versão; antes disso, aparece o código da imagem.
- **Reiniciar o backend:** botão no cartão *Backend (pods)*, com confirmação. Troca uma instância por vez, sem parar o serviço, e é
  recusado se já houver uma troca em andamento. Os outros módulos têm uma instância só e sairiam do ar, por isso não têm botão.

*Segurança do botão:* o navegador não fala com a API do Kubernetes. O nginx do painel (`portal/ops.js`) monta o pedido, com uma conta
que só enxerga o Deployment `backend`, e a policy `portal-so-reinicia` (`portal.yaml`) recusa qualquer mudança que não seja o reinício,
mesmo com o token dessa conta em mãos. Cada reinício fica no log do painel: `{namespace="monitoring", app="portal"} |= "reinício"`.

O status vem do **blackbox-exporter** (sondas HTTP/TCP a cada 30 s, métrica `probe_success`) lida do Prometheus.
Para incluir um módulo novo: adicione um alvo em `deploy/k8s/monitoring/prometheus.yaml` (jobs `probe-http` /
`probe-tcp`, com os rótulos `svc` e `tier`) e um cartão em `deploy/k8s/monitoring/portal/index.html`.
Se o módulo ficar em outro namespace, libere a sonda em `deploy/k8s/infra/networkpolicy.yaml`
(`allow-blackbox-probes`).

**Headlamp (`https://k8s.<BASE>`)** é a interface web do cluster (equivale a um `kubectl` visual): lista
pods/deployments/statefulsets, logs em tempo real, eventos, nós, volumes, certificados, **reiniciar**, **escalar**.
O login usa um **token** (não há BasicAuth porque a UI envia o próprio `Authorization: Bearer`; há limite de
requisições no Traefik):

```bash
ssh root@189.11.187.240 "KUBECONFIG=/etc/rancher/k3s/k3s.yaml kubectl -n monitoring get secret headlamp-operator-token -o jsonpath='{.data.token}' | base64 -d; echo"
```

*Permissões do token* (`ClusterRole ecommerce-operator` + `ecommerce-cluster-reader`, em `deploy/k8s/monitoring/headlamp.yaml`):
leitura geral; reiniciar/escalar Deployments e StatefulSets e apagar pods **só** nos namespaces `ecommerce` e
`monitoring`. **Não** lê Secrets, não abre shell em pods e não é *cluster-admin* — o que exigir mais (apagar
volumes, editar Secrets, mexer no sistema) é feito por SSH + `kubectl`. Para **revogar** o token:
`kubectl -n monitoring delete secret headlamp-operator-token` e reaplique os manifests (gera outro).
O mesmo conteúdo (topologia, workloads, comandos) está na seção 9 da página `/documentation` da API.

---

## 2.3 Central de credenciais (senhas e tokens)

São vários painéis, mas só **uma senha** protege a maioria (BasicAuth do Traefik); o resto tem login próprio.
Tudo é lido/gerado por **um único comando no servidor**, sem editar arquivos:

```bash
/opt/ecommerce/scripts/credentials.sh list              # sistemas e usuários (sem senhas)
/opt/ecommerce/scripts/credentials.sh show [nome|all]   # mostra a senha/token no terminal
/opt/ecommerce/scripts/credentials.sh export-csv        # CSV para o seu gerenciador de senhas (stdout)
/opt/ecommerce/scripts/credentials.sh rotate <nome>     # gera nova senha/token e aplica
```

| Nome | Para quê | Usuário | Como trocar (`rotate <nome>`) |
|---|---|---|---|
| `admin` | **Senha única** dos painéis: painel, Prometheus, Loki, RabbitMQ, MinIO, `/documentation`, `/actuator/prometheus` | `admin` | troca na hora (Traefik lê o Secret); também refaz a senha do Grafana |
| `grafana` | Grafana | `admin` | troca na hora (via `grafana cli`) |
| `headlamp` | **Token** de login da gestão do cluster | token | recria a ServiceAccount: o token antigo deixa de valer imediatamente |
| `rabbitmq` | console do RabbitMQ (depois do BasicAuth) | `rabbit_user` | `rabbitmqctl` + Secret + reinício gradual do backend |
| `minio` | console do MinIO (depois do BasicAuth) | `minio_admin` | Secret + reinício do MinIO e do backend (segundos de mídias fora) |
| `postgres-admin` | superusuário (ver todos os dados), só por túnel SSH | `postgres` | `ALTER ROLE` + Secret (backup/restore leem do Secret) |
| `postgres-app` | usuário da aplicação (sujeito ao RLS) | `ecommerce_user` | `ALTER ROLE` + Secret + reinício gradual do backend |
| `redis` | cache/sessões, só por túnel SSH | — | Secret + reinício do Redis e do backend |
| `jwt` | chave que assina os logins da API (não é senha de pessoa) | — | Secret + reinício do backend; **desloga todos** |

Fora do servidor (guarde no gerenciador de senhas e **gere** assim):

| Credencial | Como gerar/trocar |
|---|---|
| Chave SSH pessoal | `ssh-keygen -t ed25519 -C "seu-nome"`; coloque a `.pub` em `/root/.ssh/authorized_keys` (§2) |
| Chave de deploy do CI (secret `VPS_SSH_KEY`) | `ssh-keygen -t ed25519 -f deploy_key -N ""`; `deploy_key.pub` em `/home/deploy/.ssh/authorized_keys`; conteúdo de `deploy_key` no secret do GitHub; apague o arquivo local (§5) |
| `VPS_KNOWN_HOSTS` | `ssh-keyscan -t ed25519 189.11.187.240` |
| Token do Gestor de Projetos | no gestor: **Perfil → Token de API → Gerar** (formato `gp_live_…`); revoga/gera outro no mesmo lugar |
| Token do Headlamp | `credentials.sh show headlamp` (ou §2.2) |

**Boas práticas**

- **Gerenciador de senhas:** use um (Bitwarden, 1Password…) como cofre único da equipe. Importe de uma vez:
  `ssh root@189.11.187.240 /opt/ecommerce/scripts/credentials.sh export-csv > credenciais.csv` (no *seu* computador),
  importe o CSV (formato Bitwarden; o 1Password também lê) e **apague o `credenciais.csv`**. O script não grava
  senhas em disco além do `/root/admin-credentials.txt` (modo 600).
- **Rotação:** troque `admin`, `grafana` e `headlamp` a cada 90 dias ou quando alguém sair da equipe; depois de
  trocar, reimporte o CSV. Troque tudo imediatamente se um arquivo/terminal com senhas vazar.
- **Nunca** coloque senhas em git, chat ou tickets. O Gestor de Projetos é público para sugestões: não registre segredos lá.
- **Login único (SSO) de verdade** (um só login para Grafana, MinIO, RabbitMQ e Headlamp) exige um provedor
  OIDC (Keycloak/Authentik) rodando no cluster: é viável, mas é uma peça nova a manter (uns 500 MB de RAM);
  está no backlog do projeto. Até lá, a combinação "senha única nos painéis + cofre de senhas" cobre o uso diário.

---

## 3. Rotina diária

```bash
export KUBECONFIG=/etc/rancher/k3s/k3s.yaml
kubectl -n ecommerce get pods -o wide           # tudo Running/Ready?
kubectl -n ecommerce get hpa,pdb                # autoscaling e disponibilidade mínima
kubectl top pods -n ecommerce                   # CPU/memória (precisa do metrics-server, já vem no k3s)
kubectl -n ecommerce get certificate            # READY=True; renovação é automática
df -h /                                         # disco (alerta acima de 80%)
```

Saúde pública: `curl https://api.189-11-187-240.sslip.io/actuator/health/readiness` → `{"status":"UP"}`.

### Logs

(Histórico de 7 dias e busca no Grafana/Loki — §2.1. Abaixo, os logs ao vivo pelo `kubectl`.)

```bash
kubectl -n ecommerce logs deploy/backend --tail=200 -f          # um pod do backend
kubectl -n ecommerce logs -l app=backend --tail=100 --prefix    # todos os pods
kubectl -n ecommerce logs postgres-0 --tail=100
kubectl -n ecommerce logs --previous <pod>                      # container que reiniciou
```

### Reiniciar

```bash
kubectl -n ecommerce rollout restart deploy/backend             # rolling restart, sem downtime
kubectl -n ecommerce rollout restart statefulset/redis          # bancos/filas: causam breve indisponibilidade
```

---

## 4. Escalar

O backend escala **sozinho** (HPA: 2 a 5 réplicas, alvo de 70% de CPU). Para mudar os limites, edite
`deploy/k8s/app/backend.yaml` (`minReplicas`/`maxReplicas`) e faça PR.

Escala manual temporária (volta ao HPA depois):

```bash
kubectl -n ecommerce scale deploy/backend --replicas=4
```

Limites reais: o servidor tem 4 vCPU/16 GB. Cada réplica pede 0,5 vCPU/768 Mi e pode usar até 1,5 vCPU/1,5 Gi.
Cada réplica aceita 1.000 conexões ao mesmo tempo (`SERVER_TOMCAT_MAX_CONNECTIONS`); acima disso, elas esperam.
Passar de ~5 réplicas exige mais máquina. Cuidado com o pool de conexões: `HIKARI_MAX_POOL_SIZE=15` por
réplica × réplicas ≤ `max_connections=100` do Postgres.

---

## 5. Deploy, rollback e pipeline

### Fluxo normal

1. PR para `main` → CI roda (testes, smoke test com Postgres real, gitleaks, CodeQL, Trivy, hadolint,
   kubeconform, build e scan da imagem).
2. Merge → CI publica a imagem **assinada** no GHCR → o workflow **CD** dispara.
3. CD (ambiente `production`, pode exigir aprovação) verifica a assinatura, envia os manifests ao
   servidor e roda `remote-deploy.sh`: aplica por **digest**, espera o rollout, faz smoke test HTTPS e
   **volta sozinho** à versão anterior se falhar.

Atualização sem downtime vem de: `maxUnavailable: 0`, `readiness` probe, `preStop sleep 15`,
graceful shutdown do Spring e `PodDisruptionBudget`.

### Rollback

```bash
# a) pelo GitHub: Actions → "CD - Deploy Kubernetes" → Run workflow → informe o SHA anterior
# b) direto no servidor (emergência):
kubectl -n ecommerce rollout undo deploy/backend
kubectl -n ecommerce rollout status deploy/backend
kubectl -n ecommerce rollout history deploy/backend
```

> Rollback **não desfaz migrations de banco**. Veja §7.

### Secrets do GitHub (Settings → Secrets → Actions)

| Secret | Conteúdo |
|---|---|
| `VPS_HOST` | `189.11.187.240` |
| `VPS_USERNAME` | `deploy` |
| `VPS_SSH_KEY` | chave **privada** ed25519 do usuário `deploy` |
| `VPS_KNOWN_HOSTS` | saída de `ssh-keyscan -t ed25519 189.11.187.240` |
| `VPS_PORT` | opcional (padrão 22) |

Crie também o *Environment* `production` (recomendado: *required reviewers* para aprovar cada deploy).

**Rotacionar a chave de deploy:** gere outro par (`ssh-keygen -t ed25519 -N ""`), adicione a pública em
`/home/deploy/.ssh/authorized_keys`, atualize `VPS_SSH_KEY`, teste um deploy e então remova a antiga.

### Quando o pipeline barra

| Falha | O que fazer |
|---|---|
| **Trivy (dependências/imagem)** | Pacote do Ubuntu (`login`, `openssl`…): o `Dockerfile` já aplica as atualizações, mas o CI pode reaproveitar uma camada antiga; apague o cache em Actions → Caches e rode de novo. Biblioteca Java: atualize a dependência (`pom.xml`, propriedades `*.version` sobrescrevem o BOM do Spring Boot). Só use `.trivyignore` com justificativa escrita (por que não se aplica) e plano de remoção. |
| **Gitleaks** | Remova o segredo do código, **revogue/rotacione** a credencial (ela já vazou) e reescreva o commit se ainda não foi mergeado. |
| **Migrations imutáveis** | Você alterou/apagou uma migration existente. Reverta e crie uma nova `V<n+1>__*.sql`. |
| **Smoke test (Flyway/Hibernate)** | A aplicação não sobe com o banco real: veja o log do job (`app.log`). |
| **kubeconform / hadolint** | Erro de sintaxe nos manifests/Dockerfile. |
| **Verificação cosign (CD)** | Imagem não foi assinada pelo `ci.yml` deste repositório — não implante; investigue. |

Actions de terceiros estão fixadas por versão (Trivy, por hash de commit). Revise e atualize
periodicamente (Dependabot para `github-actions` é uma boa adição).

---

## 6. Segredos e configuração

```bash
kubectl -n ecommerce get secret ecommerce-secrets -o jsonpath='{.data.JWT_SECRET}' | base64 -d   # ler um valor
```

Chaves do Secret: `POSTGRES_ADMIN_PASSWORD`, `DATABASE_PASSWORD`, `REDIS_PASSWORD`,
`RABBITMQ_PASSWORD`, `MINIO_ROOT_PASSWORD`, `JWT_SECRET`. Foram geradas aleatoriamente pelo
`bootstrap-server.sh`. O bootstrap **não recria** um Secret existente.

**Trocar CORS / URL pública (ex.: nova URL do frontend):**

> O comando abaixo **substitui o ConfigMap inteiro**. Para mudar ou acrescentar um só valor, use `patch`: `kubectl -n ecommerce patch configmap ecommerce-env --type merge -p '{"data":{"CHAVE":"valor"}}'`.

```bash
kubectl -n ecommerce create configmap ecommerce-env \
  --from-literal=CORS_ALLOWED_ORIGINS=https://novo-site.netlify.app \
  --from-literal=AWS_PUBLIC_ENDPOINT_URL=https://s3.189-11-187-240.sslip.io \
  --dry-run=client -o yaml | kubectl apply -f -
kubectl -n ecommerce rollout restart deploy/backend
```

> **Estado em produção (22/12/2026):** o registro `…0100` do banco restaurado é a conta **pessoal do dono** (`victor.hugo.mrts@gmail.com`, SUPER_ADMIN), não a conta de desenvolvimento.
> Por isso `APP_SECURITY_BOOTSTRAP_ADMIN_EXPIRY_DAYS=0` (sem expiração) e a conta ficou ativa, com a senha dele. Em ambientes novos o padrão `45` vale para o admin do seed.
> Para ter uma conta de desenvolvimento temporária em produção, crie outro usuário e aponte `app.security.bootstrap-admin.id` para ele.

**Conta administrativa inicial TEMPORÁRIA (45 dias).** O usuário do seed (`admin@livrariamatriz.com.br`,
senha de desenvolvimento documentada) existe para a configuração inicial. Em produção ele **expira sozinho**:
`ecommerce-env` tem `APP_SECURITY_BOOTSTRAP_ADMIN_EXPIRY_DAYS=45` (0 desliga). Na 1ª subida com o valor > 0 a
conta ganha `expires_at = agora + 45 dias` (reinícios **não** renovam). Depois dessa data o login é recusado e uma
rotina diária (03:30) inutiliza a conta (desativada, senha inválida, e-mail/nome anonimizados; a trilha de
auditoria é imutável e preservada). O aviso `Conta administrativa inicial é TEMPORÁRIA: expira em …` aparece nos
logs a cada subida. **Crie os administradores definitivos antes do prazo.** Enquanto a conta existe, a senha é
conhecida: o login tem limite de 5 falhas/15 min por e-mail (429) e toda a atividade fica na trilha de auditoria.
Para estender o prazo: `UPDATE users SET expires_at = now() + interval '15 days' WHERE id = '00000000-0000-0000-0000-000000000100'`
(como superusuário do Postgres, com `SET app.bypass_rls='true'`).

**E-mail (SMTP) e endereço da loja.** Sem isto, nenhum e-mail sai e as telas mostram o texto para copiar. Rode no servidor, com os seus dados:
```bash
kubectl -n ecommerce patch configmap ecommerce-env --type merge -p '{"data":{"MAIL_HOST":"smtp.exemplo.com","MAIL_PORT":"587","MAIL_USERNAME":"loja@exemplo.com","MAIL_FROM":"loja@exemplo.com","STORE_PUBLIC_URL":"https://ecommerce-livraria.netlify.app"}}'
read -rsp 'Senha do e-mail: ' P; kubectl -n ecommerce patch secret ecommerce-secrets -p "{\"stringData\":{\"MAIL_PASSWORD\":\"$P\"}}"; unset P
kubectl -n ecommerce rollout restart deploy/backend
```

**Rotacionar segredos:** use `credentials.sh rotate <nome>` (§2.3) — ele já faz cada passo na ordem certa
(banco/serviço, Secret e reinício do backend). Os blocos abaixo mostram o que ele executa, para casos manuais.

**Rotacionar senha do Postgres do app** (precisa alterar no banco **e** no Secret):

```bash
NEW=$(head -c 48 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c 32)
PW=$(kubectl -n ecommerce get secret ecommerce-secrets -o jsonpath='{.data.POSTGRES_ADMIN_PASSWORD}' | base64 -d)
kubectl -n ecommerce exec postgres-0 -- env PGPASSWORD=$PW psql -U postgres -c "ALTER ROLE ecommerce_user PASSWORD '$NEW'"
kubectl -n ecommerce patch secret ecommerce-secrets -p "{\"stringData\":{\"DATABASE_PASSWORD\":\"$NEW\"}}"
kubectl -n ecommerce rollout restart deploy/backend
```

> Os Secrets do Kubernetes ficam **cifrados em repouso** no k3s (`--secrets-encryption`), mas quem tem
> acesso root ao servidor lê tudo. Mantenha a lista de chaves SSH curta.

---

## 7. Banco de dados

- **Postgres 16, instância única** (`postgres-0`). O app usa o usuário `ecommerce_user`, que **não é
  superusuário** — isso é intencional: superusuários ignoram o *Row Level Security* que isola os
  tenants. O superusuário `postgres` é só para administração.
- **Migrations:** o Flyway roda ao subir o backend (com lock, seguro com várias réplicas).
  Durante um rolling update **a versão antiga e a nova rodam juntas**, então toda migration precisa ser
  compatível com a versão anterior do código:
  - ✅ adicionar tabela/coluna (nullable ou com default), criar índice
  - ⚠️ renomear/remover coluna → faça em duas etapas (deploy 1: código que não usa mais; deploy 2: migration que remove)
- Acessar o banco:
  ```bash
  PW=$(kubectl -n ecommerce get secret ecommerce-secrets -o jsonpath='{.data.POSTGRES_ADMIN_PASSWORD}' | base64 -d)
  kubectl -n ecommerce exec -it postgres-0 -- env PGPASSWORD=$PW psql -U postgres -d ecommerce_db
  ```

### Backup

`deploy/scripts/backup-cluster.sh` (copiado para `/opt/ecommerce/scripts/`) gera, em
`/var/backups/ecommerce/<data>/`: dump do Postgres (`pg_dump -Fc`), tar do volume do MinIO, cópia do
Secret e `SHA256SUMS.txt`. Leva ~40 s. Retenção padrão: 7 dias.

**Agendamento (ativo):** cron diário às 03:10 em `/etc/cron.d/ecommerce-backup` (log em `/var/log/ecommerce-backup.log`).
Cada backup só é considerado válido quando recebe o marcador `.complete` (gravado no fim, depois do `SHA256SUMS.txt`).

**Cópia offsite (servidor de casa).** O VPS não alcança a rede de casa (NAT), então o servidor de casa **puxa** o backup:

| Item | Onde / como |
|---|---|
| Quem roda | servidor `home-server` (192.168.0.104, disco de 1 TB em `/mnt/hd`), usuário `home` |
| Quando | timer systemd de usuário `ecommerce-offsite.timer`, todos os dias às 04:00 (`Persistent=true`: se o servidor estava desligado, roda ao ligar) |
| Script | `~/ecommerce-offsite/offsite-pull.sh` (fonte: `deploy/offsite/`) |
| Destino | `/mnt/hd/Backups/ecommerce-livraria/<AAAAMMDD_HHMMSS>/` (retenção 30 dias), com `STATUS.txt` e `offsite.log` |
| Segurança | chave SSH exclusiva (`~/.ssh/vps_backup`). No VPS ela está em `/root/.ssh/authorized_keys` com `restrict,command="/opt/ecommerce/scripts/backup-serve.sh"`: só consegue `latest`, `get <backup>` e avisar que terminou (`ack`, `drill`), sem shell e sem alterar backups |
| Verificação | confere o `SHA256SUMS.txt` e o cabeçalho do `pg_dump`; confere de novo depois de mover para o destino; se algo sair corrompido, refaz tudo (até 6×) |

```bash
# no servidor de casa (ssh home@192.168.0.104)
cat /mnt/hd/Backups/ecommerce-livraria/STATUS.txt            # "OK <data> último=<backup>" ou "FALHA ..."
tail /mnt/hd/Backups/ecommerce-livraria/offsite.log
systemctl --user list-timers ecommerce-offsite.timer          # próxima execução
systemctl --user start ecommerce-offsite.service              # roda agora
journalctl --user -u ecommerce-offsite.service -n 50
```

> ⚠️ Os arquivos contêm as senhas do cluster (`ecommerce-secrets.yaml`) — o servidor de casa passa a ser
> parte do perímetro de segurança. Mantenha-o atualizado e com senha forte.
> ⚠️ **Diagnóstico (22/12/2026):** nos testes de instalação, ~1 em cada 3 gravações de 1,4 GB no `home-server`
> chegou corrompida (o SHA256 pegou; a cópia repetida passou). A transferência em si estava íntegra
> (streaming direto para `sha256sum` deu 4/4 corretos). Suspeita: disco/RAM do servidor de casa. Rode
> `sudo smartctl -a /dev/sda` e um teste de memória (memtest86+) quando puder; até lá a verificação + repetição protege os backups.
> **Reinstalar a cópia offsite em outra máquina:** gere um novo par de chaves, troque a linha `offsite-backup-pull@...`
> em `/root/.ssh/authorized_keys` do VPS, copie `deploy/offsite/*` e ative o timer (`systemctl --user enable --now ecommerce-offsite.timer`
> com `loginctl enable-linger <usuário>`).

### Restore

`restore-backup.sh` recebe a **pasta** de um backup diário (ou o `.tar` antigo). Ele confere os SHA256, envia o dump ao pod e confere de novo **antes** de apagar
qualquer coisa; depois recria o schema, restaura as imagens e compara a contagem de linhas de cada tabela. As imagens que estavam lá ficam em `<volume>.antes-<data>`.

```bash
ls /var/backups/ecommerce/                                                     # escolha um backup com o arquivo .complete
FORCE=1 /opt/ecommerce/scripts/restore-backup.sh /var/backups/ecommerce/<data> # FORCE=1: aceita sobrescrever um banco com dados
```
No fim, o backend volta sozinho. Se os backups do VPS se perderam, envie a pasta do servidor de casa antes:
`scp -r /mnt/hd/Backups/ecommerce-livraria/<data> root@<VPS>:/var/backups/ecommerce/`.
Num servidor novo, rode `bootstrap-server.sh` e recupere as senhas do `ecommerce-secrets.yaml` que está no backup.

### Teste de restauração (a cada 3 meses)

O `home-server` restaura sozinho o backup mais recente num Postgres e num MinIO descartáveis, compara as contagens e abre 30 imagens. Não toca na produção.

```bash
cat /mnt/hd/Backups/ecommerce-livraria/RESTORE.txt        # resultado do último teste
~/ecommerce-offsite/restore-drill.sh                      # testar agora (cerca de 1 min)
systemctl --user list-timers ecommerce-restore-drill.timer
```
Primeiro teste, em 28/12/2026: **OK em 41 s** (backup de 27/12, 676 produtos, 30 de 30 imagens).

### Atualizar os scripts no servidor

O deploy copia só `deploy/k8s` e `remote-deploy.sh`. Quando outro script de `deploy/scripts/` mudar, copie à mão, a partir da pasta do projeto:
```bash
scp deploy/scripts/{backup-cluster,backup-serve,ops-metric,restore-backup}.sh root@189.11.187.240:/opt/ecommerce/scripts/
ssh root@189.11.187.240 'chmod 755 /opt/ecommerce/scripts/*.sh && /opt/ecommerce/scripts/backup-cluster.sh'
```

---

## 8. Certificados HTTPS

O cert-manager emite e renova sozinho os certificados (Let's Encrypt, desafio HTTP-01 pela porta 80;
renovação ~30 dias antes de vencer).

```bash
kubectl -n ecommerce get certificate,challenge
kubectl -n ecommerce describe certificate api-tls
```

Se o desafio ficar `pending`: `kubectl -n ecommerce describe challenge` mostra o motivo. Já aconteceu um
`502`: as NetworkPolicies bloqueavam o Traefik de falar com o pod temporário do desafio — a regra
`allow-acme-http01-solver` resolve. Não remova a porta 80 do firewall.

Let's Encrypt limita 5 certificados duplicados por semana por domínio: não fique apagando/recriando
`api-tls`/`s3-tls` em loop.

**Quando tiver domínio próprio:** crie registros `A` para `api.seudominio` e `s3.seudominio` apontando
para o IP, troque `API_HOST`/`S3_HOST` em `/opt/ecommerce/host.env` (e o `bootstrap-server.sh` para
novas instalações), atualize `CORS_ALLOWED_ORIGINS`/`AWS_PUBLIC_ENDPOINT_URL`, reescreva as URLs de
mídia no banco (`UPDATE product_images SET image_url = replace(image_url, 'sslip.io-antigo', 'novo')` e o
mesmo em `tenants.settings_json`), rode um deploy e atualize `NEXT_PUBLIC_API_URL` no Netlify.

---

## 9. Manutenção do servidor e do cluster

| Tarefa | Frequência | Como |
|---|---|---|
| Atualizações do Ubuntu | automáticas (segurança) | `apt update && apt list --upgradable`; reinicie se `/var/run/reboot-required` existir |
| Reiniciar o servidor | quando o kernel atualizar | ver abaixo |
| Atualizar k3s | a cada 1–3 meses | ver abaixo |
| Atualizar cert-manager | a cada 6 meses | `kubectl apply -f https://github.com/cert-manager/cert-manager/releases/download/<versão>/cert-manager.yaml` |
| Imagens de Postgres/Redis/RabbitMQ/MinIO | quando houver CVE/versão menor | altere a tag em `deploy/k8s/infra/*.yaml` via PR (Postgres: só versão **menor** da 16; major exige dump/restore) |
| Dependências Java | contínuo | o Trivy do CI avisa; mantenha a linha atual do Spring Boot (4.2.x) com suporte aberto e suba a cada minor: quando o suporte aberto acaba, CVE novo **bloqueia o deploy** sem correção gratuita (aconteceu com o 3.5 em 23/12) |
| Teste de restore | trimestral | §7 |

**Reiniciar o servidor:** o backend tem 2 réplicas, mas os bancos são instância única e o nó também —
**haverá 1–3 minutos de indisponibilidade**. Faça em horário de baixo movimento e confirme depois:
`kubectl get nodes` e `kubectl -n ecommerce get pods` (tudo volta sozinho; StatefulSets recriam os volumes).

**Atualizar o k3s:**
```bash
curl -sfL https://get.k3s.io | sh -s - server --write-kubeconfig-mode 640 --write-kubeconfig-group deploy \
  --secrets-encryption --kube-apiserver-arg=audit-log-path=/var/log/k3s-audit.log
```
(repita as mesmas flags da instalação; faça backup antes e leia as notas da versão — pule no máximo uma versão menor por vez).

---

## 10. Solução de problemas

| Sintoma | Causa provável | Ação |
|---|---|---|
| `ERR_CERT_AUTHORITY_INVALID` no navegador | Certificado ainda não emitido / backend não está no ar (Traefik serve o certificado padrão) | `get pods`, `get certificate,challenge` (§8) |
| Pod `CreateContainerConfigError` — *"image has non-numeric user (appuser)"* | `runAsNonRoot` exige UID numérico | O Dockerfile usa `USER 10001:10001` e o pod `runAsUser: 10001`. Se voltar, confira os dois |
| `ImagePullBackOff` | Pacote do GHCR privado ou digest inexistente | Torne o pacote público em GitHub → Packages → Settings, ou crie um `imagePullSecret` |
| Pod `0/1 Running` por muito tempo | Aplicação não ficou *ready* (banco/redis/rabbit fora, migration falhando) | `logs <pod>`; `describe pod` (eventos/probes) |
| API lenta ou sem resposta com os pods *Ready* | Limite de conexões atingido. As sondas usam a porta 8081 e continuam respondendo, de propósito | `kubectl top pods`; `get hpa`; aumente as réplicas (§4) |
| `502`/`503` pela API | Sem pods *Ready* ou NetworkPolicy bloqueando | `get endpoints backend`; revise `deploy/k8s/infra/networkpolicy.yaml` |
| Frontend: "Erro ao conectar com o servidor" | URL da API errada no Netlify, CORS ou certificado | Console do navegador; `NEXT_PUBLIC_API_URL`; `CORS_ALLOWED_ORIGINS` (§6) |
| Imagens de produto quebradas | URL de mídia no banco aponta para host errado | Conferir `product_images.image_url`; §8 (troca de domínio) |
| HPA `unknown`/`FailedGetResourceMetric` logo após subir | metrics-server ainda coletando | Aguarde 1–2 min; `kubectl top pods` |
| Deploy do CD falha no rollout | Imagem nova com erro | O script já fez rollback; veja `logs` do pod novo e o log do job |
| Grafana/Prometheus/Loki 401 | BasicAuth ausente/errado, ou Secret `admin-basic-auth` não existe no namespace | `cat /root/admin-credentials.txt`; rode `bootstrap-monitoring.sh` |
| Loki `503 Ingester not ready` | Acabou de subir (leva ~30 s) | Aguarde e tente de novo |
| Pedido pago sem NF-e | RabbitMQ fora do ar na hora do pagamento, ou 3 falhas na emissão (a mensagem fica em `queue.nfe.emission.dlq`) | Veja "NF-e não emitida" abaixo |
| Disco cheio | Logs, imagens antigas, backups | `df -h`; `k3s crictl rmi --prune`; `journalctl --vacuum-time=7d`; apagar backups antigos |
| Postgres não sobe | Disco/permissão do volume | `logs postgres-0`; `describe pod postgres-0`; `df -h` |

**NF-e não emitida:** ache os pedidos no log, corrija a causa e emita pelo Admin (a emissão é segura para repetir: nunca gera duas notas). Depois esvazie a fila de falhas.

```bash
kubectl -n ecommerce logs -l app=backend --tail=-1 --since=72h | grep -E "NF-e do pedido"
kubectl -n ecommerce exec rabbitmq-0 -- rabbitmqctl list_queues name messages consumers
kubectl -n ecommerce exec rabbitmq-0 -- rabbitmqctl purge_queue queue.nfe.emission.dlq   # só depois de emitir as notas
```

Comandos úteis de diagnóstico:

```bash
kubectl -n ecommerce describe pod <pod>              # eventos, probes, motivo de falha
kubectl -n ecommerce get events --sort-by=.lastTimestamp | tail -20
kubectl -n ecommerce exec -it deploy/backend -- sh   # shell no container (imagem enxuta)
kubectl -n ecommerce port-forward svc/minio 9000:9000   # acesso temporário ao MinIO (127.0.0.1)
journalctl -u k3s -n 100 --no-pager                  # logs do próprio k3s
```

---

## 11. Limites conhecidos e evolução

- **Não é 100% disponível.** Atualizações do app não derrubam o serviço, mas há **um único servidor e uma
  única instância de cada banco**: reboot, falha do VPS ou do disco = indisponibilidade/perda de dados
  desde o último backup. Mitigações incrementais, em ordem de custo-benefício:
  1. ~~Ativar o cron de backup e copiá-lo para fora do servidor~~ — feito (§7): cron diário + cópia para o servidor de casa.
  2. Snapshots do VPS no painel da Hostinger.
  3. Postgres gerenciado (ou réplica com CloudNativePG) e MinIO substituído por S3 (a pasta
     `deploy/aws-migration` tem um caminho para a AWS).
  4. Cluster com 3 nós (k3s HA) para sobreviver à perda de uma máquina.
- **Observabilidade:** Prometheus, Loki, Promtail e Grafana (§2.1) + **alertas** (Alertmanager → Telegram, §12),
  `node-exporter` (CPU/RAM/disco do servidor) e `kube-state-metrics` (pods/deployments). Ainda **faltam** os
  exporters de PostgreSQL, Redis, RabbitMQ e MinIO. Se o VPS inteiro cair, quem avisa é o **vigia externo** (§12.4).
- **Capacidade medida em 28/12/2026:** a página do livro atende 40 acessos por segundo com folga; a vitrine inteira leva cerca de
  0,4 s (antes da correção do mesmo dia, 3 s). Números e roteiros em `load-tests/README.md`.
- **Spring Boot 4.2** (migrado em 26/12/2026) **e Java 25 LTS** (28/12/2026). O `.trivyignore` está vazio. A versão do Java fica em três lugares, que mudam juntos: `pom.xml` (`java.version`), `Dockerfile` (as duas imagens) e `.github/workflows/ci.yml` (`java-version`).
- `docker-compose.vps.yml` e `docker-compose.yml` continuam no repositório apenas para
  desenvolvimento local; **produção é Kubernetes**.

---

## 12. Alertas (Telegram + Alertmanager)

### 12.1 Como funciona
`prometheus-rules` (ConfigMap, `deploy/k8s/monitoring/alerting.yaml`) define as regras; o Prometheus avalia a cada 30 s e envia
ao **Alertmanager**, que agrupa e entrega ao **Telegram** (e avisa quando o problema some — mensagem 🟢). Regras ativas:

| Grupo | Alerta | Dispara quando |
|---|---|---|
| disponibilidade | `ModuloForaDoAr` | `probe_success == 0` por 2 min (qualquer módulo do painel) |
| | `ApiLenta`, `CertificadoTLSVencendo` e `CertificadoNaoRenovado` (<14 dias; o segundo cobre todos os certificados), `PrometheusSemDadosDoBackend` | |
| kubernetes | `PodReiniciandoSemParar`, `PodNaoPronto`, `DeploymentSemReplicasDisponiveis` | |
| servidor | `DiscoDoServidorCheio` (<15% livre), `MemoriaDoServidorAlta` (>90%), `CPUDoServidorAlta` | |
| aplicação | `BackendErros5xx` (>5%), `BackendMemoriaJVMAlta`, `PoolDeConexoesEsgotado` | |
| dados | `ColetaDeMetricasParada`, `PostgresSemConexao`, `PostgresConexoesQuaseEsgotadas`, `PostgresTransacaoLonga`, `PostgresDeadlock`, `RedisMemoriaAlta` | guia no §12.5 |
| | `FilaDeFalhasComMensagens`, `FilaAcumulando`, `FilaSemConsumidor` | algo deixou de ser processado (ex.: nota fiscal) |
| backup | `BackupAtrasado` (30 h), `CopiaExternaAtrasada` (54 h), `TesteDeRestoreAtrasado` (100 dias) | começam a valer depois da primeira execução com os scripts novos (§7) |
| vigia | `Watchdog` | sempre ativo (prova que o caminho Prometheus→Alertmanager funciona; não vai para o Telegram) |

As mensagens trazem o nome do módulo (nunca endereços internos como `backend.ecommerce:8080`, que não abrem fora do cluster) e links para o painel e o Grafana.
Ver alertas: Prometheus → *Alerts* (`https://prometheus.<base>/alerts`). Silenciar durante manutenção:
`kubectl -n monitoring port-forward svc/alertmanager 9093` e abra `http://localhost:9093` → *Silences*.

### 12.2 Configurar o Telegram (uma vez)
1. No Telegram, abra o **@BotFather** → `/newbot` → escolha nome e usuário (termina em `bot`). Ele devolve o **token** (`123456:ABC...`).
2. Abra seu novo bot e envie `/start` (um bot só pode escrever para quem falou com ele). Para um **grupo**: crie o grupo, adicione o bot e mande uma mensagem.
3. Descubra o **chat id**: abra `https://api.telegram.org/bot<TOKEN>/getUpdates` no navegador (ou `curl`) depois de mandar `/start`;
   procure `"chat":{"id":123456789,...}` (para grupos o id é **negativo**, ex. `-1001234567890`).
4. Grave as duas informações **em um arquivo no seu computador** (nunca no chat, nunca no git), por exemplo `~/Documents/Projects/outros/telegram-alertas.env`:
   ```
   TELEGRAM_BOT_TOKEN=123456:ABC...
   TELEGRAM_CHAT_ID=123456789
   ```
5. Envie ao servidor e ative (o script valida o token, manda uma mensagem de teste e cria o Secret do Alertmanager):
   ```bash
   scp ~/Documents/Projects/outros/telegram-alertas.env root@189.11.187.240:/root/.alerts-telegram.env
   ssh root@189.11.187.240 'chmod 600 /root/.alerts-telegram.env && /opt/ecommerce/scripts/alerts-setup.sh'
   ```
6. Teste de ponta a ponta: `kubectl -n ecommerce scale deploy/backend --replicas=0` por ~3 min dispara `ModuloForaDoAr` (volte com `--replicas=2`).
   Trocar o bot/chat: edite `/root/.alerts-telegram.env` e rode o script de novo. Desligar: `alerts-setup.sh off`.
   **Se o token vazar:** `@BotFather` → `/revoke`, atualize o arquivo e rode o script.

### 12.3 App próprio de alertas (sem terceiros) — viabilidade
Resumo (detalhes em `deploy/docs/DESIGN-SSO-E-ALERTAS.md`): é viável, mas **"sem nenhum terceiro" não é possível para notificação push em celular** —
Android/iOS só entregam push com tela bloqueada através do FCM/APNs. Caminhos reais, do mais simples ao mais independente:
(1) o Telegram atual; (2) **ntfy** auto-hospedado (Android sem Google via UnifiedPush; iOS usa o relay do ntfy.sh só como "cutucada", sem o conteúdo);
(3) **PWA de alertas próprio** com Web Push (VAPID): hospedado por nós, mas o push passa pelo serviço do navegador/Apple/Google;
(4) **SMS por modem GSM USB** no servidor de casa: 100% independente de terceiros de internet (só a operadora). O Alertmanager já fala webhook,
então qualquer um deles entra como um novo `receiver` sem mexer nas regras — por isso o Telegram é um bom começo.

### 12.4 Vigia externo
Alerta que mora dentro do VPS não avisa se o VPS inteiro cair. Por isso um timer do systemd no **nuctuc-server** (servidor de casa, §14) testa
a cada minuto, pela internet, a API (`/actuator/health/readiness`) e a loja no Netlify, e manda a mensagem **direto ao Telegram**, sem passar pelo VPS.

| Situação | O que acontece |
|---|---|
| 3 falhas seguidas (cerca de 3 min) | 🔴 com o alvo e o diagnóstico: "o servidor inteiro não responde" ou "o servidor responde, mas a aplicação não" |
| continua fora | repete a cada 1 h |
| voltou | 🟢 com o tempo que ficou fora |
| falta internet em casa | a rodada é ignorada (não acusa o VPS) |
| Telegram não respondeu | tenta de novo no minuto seguinte |
| tudo bem | ✅ uma mensagem por semana. **Se ela parar de chegar, o próprio vigia parou** |

Fica no `nuctuc-server`, e não no `home-server`, porque este passa semanas desligado e tem memória defeituosa.

**Instalar ou atualizar** (no nuctuc-server, com o usuário comum; fonte em `deploy/vigia/`):
```bash
mkdir -p ~/.config/ecommerce-vigia
cp deploy/vigia/env.example ~/.config/ecommerce-vigia/env   # preencha com o mesmo bot e chat do §12.2; nunca no git nem no chat
deploy/vigia/instalar.sh                                    # envia uma mensagem de teste e liga o timer
sudo loginctl enable-linger $USER                           # uma vez: mantém o vigia rodando sem ninguém logado e após reiniciar
```
**Operar:**
```bash
~/ecommerce-vigia/vigia.sh status                           # situação de cada alvo
~/ecommerce-vigia/vigia.sh teste                            # mensagem de teste
journalctl --user -u ecommerce-vigia.service -n 20
systemctl --user stop ecommerce-vigia.timer                 # pausar (manutenção); "start" religa
```
Alvos, número de falhas e intervalo de repetição ficam em `~/.config/ecommerce-vigia/env`. **Trocou o bot ou o token (§12.2)? Atualize também esse arquivo.**
`deploy/vigia/testar.sh` testa o script contra um servidor falso e roda no CI.

**Limites:** se a internet ou a energia de casa cair junto com o VPS, ninguém avisa. O vigia também não percebe se só o Prometheus ou o Alertmanager parar
com a API no ar: eles não são públicos.

### 12.5 Métricas de PostgreSQL, Redis, RabbitMQ e MinIO

No Grafana, pasta padrão: **Livraria - Servidor e Kubernetes** (servidor, pods, disco) e **Livraria - Bancos, Cache e Filas** (banco, Redis, filas, armazenamento e idade do backup).

| Alerta | O que fazer |
|---|---|
| `FilaDeFalhasComMensagens` | 1. Ache o pedido no log: Grafana → Loki → `{app="backend"} |= "Falha ao emitir NF-e"`. 2. Corrija a causa. 3. Emita a nota em Admin → Fiscal (repetir é seguro: não sai nota em dobro). 4. No RabbitMQ, esvazie `queue.nfe.emission.dlq` |
| `FilaSemConsumidor`, `FilaAcumulando` | veja se o backend está no ar e o log dele; `kubectl -n ecommerce rollout restart deploy/backend` |
| `PostgresConexoesQuaseEsgotadas`, `PostgresTransacaoLonga` | `SELECT pid, state, now()-xact_start, left(query,80) FROM pg_stat_activity ORDER BY 3 DESC NULLS LAST;` e, se preciso, `SELECT pg_terminate_backend(<pid>);` |
| `RedisMemoriaAlta` | cheio, o Redis descarta sessões e limites de login; aumente `maxmemory` em `deploy/k8s/infra/redis.yaml` |
| `ColetaDeMetricasParada` | `kubectl -n ecommerce get pods | grep exporter` e o log do pod |
| `BackupAtrasado`, `CopiaExternaAtrasada`, `TesteDeRestoreAtrasado` | §7 |

---

## 13. Segurança de acesso à API

- **Limite de tentativas de login:** 5 falhas em 15 min por (tenant, e-mail) bloqueiam novas tentativas com **HTTP 429 + `Retry-After`**
  (contador no Redis; se o Redis cair o login continua, e o erro é registrado). Configurável: `app.security.login.max-failures` /
  `app.security.login.window-minutes`. Para liberar alguém antes: `redis-cli DEL auth:login-fail:<tenant>:<email>`.
- **Conta administrativa inicial temporária (45 dias):** ver §2.3. Após o prazo ela é inutilizada automaticamente.
- **Erros do cliente são 4xx:** parâmetro/cabeçalho ausente → 400, método → 405, mídia → 415, JSON inválido → 400 (antes eram 500).
- **"Meus Pedidos":** usuário `CUSTOMER` só lista/lê/cancela os próprios pedidos; despachar, entregar, boleto e confirmar pagamento são só da equipe.
- **Carrinho e checkout:** o dono é sempre o usuário do login; `customerId` enviado na chamada é ignorado. Login vencido nessas rotas responde **401** (o site renova sozinho).
- **Desativar um produto ou variação** impede novas vendas na loja na hora, inclusive para quem já o tinha no carrinho. Pedidos já feitos seguem. Use o botão de ligar/desligar em Admin → Catálogo (o filtro "Desativados" lista todos).
  No PDV, livro, variação ou kit desativado aparece **só na busca**, com o aviso "Desativado: só para consulta" e o estoque da filial, e não pode ser vendido. O caixa recebe a mudança na próxima sincronização; antes disso, a API recusa a venda se houver internet.
  Para vender o que restou na prateleira, reative o livro no Catálogo. Venda feita sem internet antes da desativação é aceita.
- **Preço e frete do checkout:** valem o preço promocional e o frete do momento da confirmação. Se mudarem com o cliente na tela, a compra é recusada com "O valor da compra mudou" e ele confirma o novo total.
  Frete grátis: loja sem configuração usa **R$ 150**; ajuste ou desligue (0) em **Admin → Frete**.
- **Isolamento entre lojas:** o login só vale na própria loja; `X-Tenant-ID` de outra responde **403** (log: `Acesso entre lojas recusado`). Chamada pública sem a loja responde **400**.
- **O que cada papel acessa:**

  | Área | Cliente | Caixa (`ATTENDANT`) | Gerente | Admin da loja |
  |---|---|---|---|---|
  | Próprios pedidos, e-books comprados | ✅ | ✅ | ✅ | ✅ |
  | PDV, estoque, filiais, consulta de notas | — | ✅ | ✅ | ✅ |
  | Orçamentos, métricas, catálogo com preço de custo, emitir NF-e | — | — | ✅ | ✅ |
  | Usuários, auditoria, cancelar nota | — | — | — | ✅ |

- **`SUPER_ADMIN` acessa todas as lojas.** Só outro `SUPER_ADMIN` cria ou altera um. Para criar o primeiro, no Postgres: `SET app.bypass_rls='true'; UPDATE users SET role='SUPER_ADMIN' WHERE email='<e-mail>';`
- **Bloquear, mudar papel ou filiais vale na hora** (Admin → Usuários): a próxima ação da pessoa já usa a nova situação. Bloquear ou trocar a senha desconecta todos os aparelhos; "Sair" desconecta só aquele.
  Para desconectar alguém sem bloquear, no Postgres: `SET app.bypass_rls='true'; UPDATE users SET session_version = session_version + 1 WHERE email='<e-mail>';`
  Para desconectar **todos** os usuários (suspeita de vazamento), rode o mesmo comando sem o `WHERE`.
- **Acesso por filial** (Admin → Usuários → Filiais com Acesso Autorizado): gerentes e caixas operam só as filiais e eventos marcados; as demais respondem **403** ("Seu usuário não tem acesso a esta filial").
  **Nenhuma marcada = acesso a todas.** Administradores sempre acessam todas. Filial ou evento criado depois precisa ser marcado para quem é limitado (exceto o evento criado pela própria pessoa).
- **Swagger/OpenAPI continua público** (decisão do dono do projeto). O que o torna seguro: quase todos os endpoints exigem autenticação,
  e as rotas públicas são só catálogo, carrinho/checkout, frete e webhooks assinados. Revisão completa das rotas públicas: `SecurityConfig`.
- **Webhook do Pagar.me** (`POST /api/v1/webhooks/pagarme`): exige prova do segredo da loja, senão **401**.
  1. Gere um segredo: `openssl rand -hex 32`.
  2. Cadastre em **Admin → Pagamentos → Senha do Webhook** (a API nunca a devolve, só informa `hasWebhookSecret`).
  3. No painel do Pagar.me, crie o webhook com o endereço do botão **Copiar Endpoint do Webhook** (`.../webhooks/pagarme/<id da loja>`), autenticação básica com a **mesma senha** e os eventos do §16.1.
  - Recusas e divergências aparecem no log: `Webhook Pagar.me recusado` (sem segredo ou credencial errada), `não corresponde a nenhum pedido`, `valor divergente`.
  - Trocar o segredo: cadastre o novo no Admin e logo depois no Pagar.me; o que falhar no intervalo pode ser reenviado pelo Pagar.me.
- **`/api/v1/tenants`** (listar, criar, consultar por id/slug) é só `SUPER_ADMIN` e não devolve segredos. O lojista usa `/tenants/current`.
- **Limite por IP na borda (ativo):** `externalTrafficPolicy: Local` (`deploy/k8s/cluster/traefik-config.yaml`) faz o Traefik enxergar o IP **real** do cliente
  (validado em 23/12 com um pod `whoami` temporário: `X-Forwarded-For` = IP público do cliente; antes era `10.42.0.1`). Sobre isso há dois `Middleware` em `deploy/k8s/app/ingress.yaml`:
  `api-ratelimit` (50 req/s por IP, rajada 200, toda a API) e `login-ratelimit` (20 req/min por IP, rajada 20, em `/api/v1/auth/**`). Excedeu → **429**.
  Isso soma ao limite por conta (5 falhas/15 min, §13). Ajustar: edite os números e faça o merge (CD aplica). Desligar: remova a anotação `router.middlewares` do Ingress.
  Reverter o IP real: `kubectl -n kube-system delete helmchartconfig traefik`.

---

> **CI falhou com `status code: 429` do Maven Central?** É limite do repositório para IPs compartilhados, não erro de código.
> O `Dockerfile` já repete o Maven até 5 vezes (`mvn-retry`); se ainda assim falhar, reexecute só o job: `gh run rerun <id> --failed`.

## 14. Servidores de casa (home-server e nuctuc-server)

| | home-server (192.168.0.104) | nuctuc-server (192.168.0.103) |
|---|---|---|
| Hardware | i5-4250U, 9,6 GB RAM (DDR3 2 GB + 8 GB, **sem ECC**), SSD 119 GB (sistema) + HD 1 TB WD10JPVX (`/mnt/hd`, 10% usado) | i5-4250U, 15 GB RAM, SSD Kingston 480 GB (65% usado) |
| Papel | backup offsite da livraria; Jellyfin, PhotoPrism, Portainer, CasaOS, Samba | Jenkins (Java, ~29% da RAM); vigia externo da livraria (§12.4) |
| Ligado | **fica desligado por semanas** (boots: 5/11, 10/11, 18/11–1/12 e 22/12) | 4 semanas ligado |
| SMART (22/12) | HD: PASSED, 0 setores realocados/pendentes, 18 122 h; **G-Sense 90** (já sofreu choques/vibração). SSD: PASSED, 37 580 h, desgaste 82%, 1 erro CRC histórico | SSD: PASSED, 20 136 h, 0 erros |
| **RAM** | ❌ **`memtester` achou falhas repetidas no mesmo endereço (`0x058d0500`)** → módulo de memória defeituoso | não testada (rodar `memtester`) |
| Feito em 22/12 | `apt upgrade` (153 pacotes), `smartd` ativo, `vm.swappiness=10` | `apt upgrade` (64 pacotes), `smartmontools` instalado, `smartd` ativo, `vm.swappiness=10` |
| Pendente | **trocar/retirar o módulo de RAM ruim** (reiniciado em 22/12; Jellyfin, PhotoPrism e Portainer voltaram) | ~~`systemd-networkd-wait-online` falhava~~ (Wi-Fi configurado sem conexão atrasava o boot): **corrigido em 22/12** com o drop-in `/etc/systemd/system/systemd-networkd-wait-online.service.d/override.conf` (espera só a `eno1`). Reiniciado em 22/12 (kernel 5.15.0-208, Jenkins voltou, sem serviços falhos) |

**O que a RAM defeituosa explica:** as gravações corrompidas de 1,4 GB (~1 em 3). Como o servidor **não tem ECC**, qualquer arquivo gravado/copiado nele pode ter sido corrompido sem aviso
(fotos do PhotoPrism, mídia, etc.). Os backups da livraria estão protegidos pelo SHA256 + repetição, mas **trate o home-server como não confiável até trocar a memória.**
Como descobrir qual módulo: desligar, retirar o de 2 GB, ligar e rodar `sudo memtester 3G 1`; se passar, o culpado era ele (o servidor continua com 8 GB). Se ainda falhar, é o de 8 GB.
Alternativa sem trocar o hardware: reservar a página defeituosa com `memmap=` no GRUB (exige achar o endereço físico com o `memtest86+` do menu de boot).

Observações:
- A cópia offsite só ocorre com o home-server **ligado**: o timer é `Persistent=true` (roda ao ligar), mas se ficar semanas desligado os backups não são copiados. Deixe-o ligado 24 h ou confira `STATUS.txt`.
- `smartd` agora monitora os discos continuamente e registra problemas no syslog (`journalctl -u smartmontools`).
- Regra combinada com o dono: **nada é apagado nem desinstalado nesses servidores sem perguntar antes.**

---

## 15. Contas de teste em produção

Em 22/12/2026 foram criadas 3 contas de teste (para validar o sistema sem usar a conta pessoal do dono), todas **expiram em 45 dias** (mesmo mecanismo da §2.3):
`claude-teste-admin@livrariamatriz.com.br` (TENANT_ADMIN, vinculada à matriz) e `claude-teste-cliente1@…` / `claude-teste-cliente2@…` (CUSTOMER).
As senhas ficam **somente** no servidor, em `/root/test-credentials.txt` (modo 600). Validação ponta a ponta:

```bash
BASE_URL=https://api.<base> ADMIN_EMAIL=<e-mail> ADMIN_PASSWORD=<senha> .github/scripts/smoke-api.sh
```
(o script cria 2 usuários `smoke-*` por execução; depois marque-os como vencidos para a rotina das 03:30 inutilizá-los:
`UPDATE users SET expires_at = now() - interval '1 minute' WHERE email LIKE 'smoke-%@example.com'` com `SET app.bypass_rls='true'`).
Validado em produção em 22/12/2026: 11 verificações OK.

## 16. Guias de uso para a equipe da loja

### 16.1 Pagamentos (Pagar.me)
**Admin > Pagamentos** mostra no topo em que modo a loja está:

| Aviso | Significado |
|---|---|
| Modo simulado | Sem chave. Todo cartão é aprovado e PIX e boleto são de mentira. |
| Ambiente de teste | Chave `sk_test_`. Chega ao Pagar.me, mas nada é cobrado. |
| Cobrança real ligada | Chave de produção. |
| Não está aceitando pagamento | Gateway desativado, ou sem chave com a simulação desligada. |

**Cancelar pedido pago:** o valor é estornado no Pagar.me antes do cancelamento. Se o estorno falhar, o pedido continua pago e o motivo aparece na janela. Se você já devolveu o dinheiro por fora, marque "Já devolvi o dinheiro de outra forma".

**Ligar a cobrança real:**
1. **Confira o modo** em Admin > Pagamentos. Com qualquer chave salva a loja deixa de simular; se a chave for inventada, o checkout para. Use "Remover chave" para voltar a simular. "Gateway Ativo" desmarcado = a loja não cobra.
2. **Conta no Pagar.me** aprovada, com as chaves de teste (`sk_test_`, `pk_test_`) e de produção (`sk_`, `pk_`).
3. **Cadastrar em Admin > Pagamentos:** ambiente, chave pública, chave secreta, senha do webhook (invente uma longa) e nome na fatura (até 13 letras).
4. **Cadastrar o webhook no painel do Pagar.me:**
   - Endereço: botão "Copiar Endpoint do Webhook".
   - Autenticação básica: usuário qualquer, senha igual à "Senha do Webhook".
   - Eventos: `order.paid`, `charge.paid`, `order.payment_failed`, `charge.payment_failed`, `charge.refunded`.
   - Sem o webhook, PIX e boleto pagos não são confirmados sozinhos.
5. **No painel do Pagar.me:** se houver lista de domínios permitidos, incluir o domínio da loja (para o token do cartão); se houver lista de IPs, incluir o do servidor.
6. **Desligar a simulação** antes de vender de verdade:
   ```
   kubectl -n ecommerce patch configmap ecommerce-env --type merge -p '{"data":{"APP_PAYMENTS_SIMULATED":"false"}}'
   kubectl -n ecommerce rollout restart deploy/backend
   ```
   Se o ConfigMap for recriado (por exemplo, pelo `bootstrap-server.sh`), aplique de novo.

**Testar com as chaves de teste antes:**
Com as chaves de teste cadastradas, compre um livro em cada caso:

| Caso | Dados | Esperado |
|---|---|---|
| Cartão aprovado | 4000000000000010, CVV 123 | Pedido pago e nota emitida |
| Cartão recusado | 4000000000000028 (conta PSP: CVV começando com 6) | Mensagem de recusa, carrinho mantido, estoque igual |
| Cartão em análise, aprovado | 4000000000000036 | "Em conferência", depois pago pelo webhook |
| Cartão em análise, recusado | 4000000000000044 | "Em conferência", depois cancelado |
| PIX pago | total até R$ 500 | Pago sozinho em segundos |
| PIX que falha | total acima de R$ 500 | Recusado ou cancelado |
| Boleto | CEP comum | Linha digitável, PDF e confirmação pelo webhook |
| Estorno | cancelar o pedido do primeiro caso | "Estornado" aqui e no painel do Pagar.me |

Se o PIX continuar pendente aqui e pago no painel do Pagar.me, o webhook está errado: confira endereço, senha e eventos.

### 16.2 Venda a prazo, consignada, doações e download gratuito
**Venda a prazo.** Orçamentos B2B > Novo Orçamento > tipo "A prazo". Use "Enviar ao comprador" (e-mail ou link copiado) ou aprove pela tela. Depois, gere o boleto e o pedido escolhendo o vencimento.

**Venda consignada.** Igual, com o tipo "Consignada". Quando o comprador aprova, o pedido aparece em Pedidos pronto para despachar. Se faltar estoque nesse momento, o orçamento fica "Aprovado" e a equipe gera o pedido depois. Ao despachar, a tela mostra se o e-mail com o boleto saiu.

**Cliente travado.** Dê baixa no boleto em aberto ou, no detalhe do orçamento, libere com um motivo. A liberação vale só para aquele orçamento.

**Doação.** Em Catálogo, mude a variação de "À venda" para "Para doação". Responda em Doações: na aprovação, escolha se o frete é do cliente (boleto de 7 dias, o envio espera o pagamento) ou da loja.

**Download gratuito.** Envie o arquivo da variação digital e escolha "Download gratuito" no Catálogo.

**Evento e balcão.** Continuam aparecendo já concluídos em Pedidos; nada mudou.

**Limitações:**
- Mudar o vencimento gera outro boleto. Se o cliente pagar o antigo, a baixa é manual.
- CNPJ com letras não é aceito.
- O despacho exige código de rastreio, inclusive em retirada no balcão e em pedido digital.
- A lista de Pedidos não separa por filial.
- O PDV e os orçamentos ainda aceitam variação marcada para doação ou download gratuito, pelo preço cadastrado.
- Solicitações de doação não avisam a equipe por e-mail; é preciso olhar a tela.

### 16.3 Central de Promoções
1. Admin → **Central de Promoções**. Filtre por situação, categoria, editora ou busca.
2. **Um livro:** digite o Preço Promocional (e as datas, se quiser) na linha e clique em **Gravar alterações**. Apagar o preço encerra a promoção.
3. **Vários:** marque as linhas (ou "Selecionar todas deste filtro"), escolha desconto em % ou preço fixo e clique em **Aplicar às selecionadas**. **Encerrar promoção** volta ao Preço de Capa.
4. **Planilha:** exporte, altere Preço Promocional, Início e Fim (dd/mm/aaaa) e importe. Confira a prévia antes de gravar.
   - Preço Promocional em branco **encerra** a promoção daquela linha. Livros que não estão na planilha não mudam.
   - O Preço de Capa da planilha não é gravado.
   - Limite de 1 MB por arquivo.

Situações: *Em promoção*, *Agendada*, *Encerrada* (prazo acabou), *Sem promoção* e *Sem efeito* (o Preço Promocional não é menor que o de Capa).

### 16.4 Conferência diária dos eventos
1. No fim do dia, abra **Conferência Diária** em Feiras & Stands (gerente) ou no PDV com o evento selecionado (atendente ou gerente).
2. Confira se os aparelhos do PDV já enviaram as vendas feitas sem internet.
3. Clique em **Conferir** no dia e digite o que contou em cada forma de pagamento. Conte o dinheiro **sem o fundo de troco**.
4. Se quiser, conte também os livros; deixe em branco o que não contar.
5. Se houver diferença, escreva a justificativa. Clique em **Fechar o dia**.
6. Para corrigir uma venda de um dia fechado, um gerente clica em **Reabrir dia** e informa o motivo. Depois é preciso fechar de novo.
7. No fim do evento, a aba **Fechamento & Conferência** mostra a soma dos dias e avisa os que faltam. Depois de finalizar o evento, não é mais possível fechar nem reabrir dias.

O fechamento não altera o estoque: se um livro sumiu, registre o extravio na aba Produtos.

### 16.5 PDV e planilhas
- **Fechamento do turno:** conte todo o dinheiro da gaveta, **com o fundo de troco** (na conferência diária do evento é o contrário). O sistema já desconta troco, sangrias e vendas canceladas.
- **Cancelar uma venda:** o valor sai do turno em que ela foi feita. Se esse turno já fechou, sai do seu turno aberto; por isso, abra o turno antes de devolver dinheiro. Sem turno aberto, a devolução fica só na auditoria.
- **Turnos fechados antes da correção de 28/12/2026** mantêm o valor esperado antigo, que podia sair maior que o certo.
- **Saldos antes da correção de 28/12/2026:** vendas simultâneas podiam baixar menos que o vendido, e o sistema não recalcula. Conte os livros mais vendidos e ajuste o saldo.
- **Planilha de saldo:** importe com a loja sem vendas, porque o valor da planilha substitui o saldo.
- **Conferência cega (só pela API, ainda sem tela):** sem transferência, compara com o saldo do sistema; livro não bipado não muda. Para conferir uma caixa recebida, receba a transferência e vincule-a. Evite vender um livro enquanto ele está sendo contado. Conferência aberta antes da correção de 28/12/2026: não concilie, abra outra.
- **Modo claro/escuro do PDV:** botão no topo do PDV. Vale para aquele aparelho e navegador, inclusive depois de sair e entrar de novo.
- **Preços na planilha:** pode usar 1234,56 ou R$ 1.234,56. No CSV, valor com vírgula vai entre aspas: "49,90". "1.234" é lido como mil duzentos e trinta e quatro reais. Linha com preço ilegível não entra e aparece na lista de falhas.
- **Planilha de produtos:** o título da coluna de preço é "Preço de Capa". Planilhas antigas, com "preco", continuam funcionando.
- O CSV salvo pelo Excel em português (ponto e vírgula) é aceito sem ajustes; nele, valores com vírgula não precisam de aspas.

### 16.6 Históricos: Pedidos, Fiscal e Orçamentos
- As três telas alcançam todo o histórico, página por página. Use o **período** para fechar um mês: escolha um atalho ou **Escolher datas** (o último dia está incluído).
- Os cartões do topo somam **todo o período**. Canal, situação e busca mudam só a lista.
- A busca aceita CPF ou CNPJ com ou sem pontuação.
- **Fiscal → Emissão Manual** lista todos os pedidos sem nota ativa, inclusive os antigos. **Selecionar página** marca só a página visível; a seleção continua ao mudar de página, para emitir tudo em um lote.
- **Nota cancelada:** o pedido volta para a lista de pendentes. Emitir de novo gera outra nota, com outro número.
- Um traço ("-") no lugar de um total quer dizer que a consulta falhou, não que o valor é zero. Clique em **Tentar novamente**.

### 16.7 Livro digital em vários arquivos

O livro é vendido inteiro, mesmo quando está dividido em capítulos. Em **Admin → Catálogo → editar o produto**, na variação digital:

1. Selecione todos os arquivos de uma vez em **Enviar E-book**. Eles entram na ordem do nome: use `01 - Introdução.pdf`,
   `02 - Capítulo 1.pdf` e assim por diante.
2. Para acrescentar um capítulo depois, use **Adicionar Arquivo(s)**: ele vai para o fim da lista.
3. Quem comprou vê **Baixar (N arquivos)** na conta e baixa cada um. No download gratuito, o botão fica na página do livro.
