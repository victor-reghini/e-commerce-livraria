# Estudo de viabilidade: login único (SSO) e app próprio de alertas

Status: **proposta para decisão** (22/12/2026). Nada aqui está implantado; o que já funciona hoje está no `ADMIN.md`.

---

## 1. Login único e gestão central de usuários/permissões

### Objetivo (pedido do dono do projeto)
Um único cadastro de pessoas e permissões para **o site** e para **as ferramentas de operação**
(Grafana, Prometheus, Loki, RabbitMQ, MinIO, Headlamp, painel central). As ferramentas só para
administradores/mantenedores; clientes da loja continuam fora desse acesso.

### Cenário atual
| Sistema | Autenticação hoje |
|---|---|
| Backend (site/PDV) | usuários e papéis próprios (`users`, `UserRole`, JWT próprio) |
| Grafana | usuário/senha próprios |
| Prometheus, Loki, painel, /documentation | BasicAuth do Traefik (um usuário compartilhado) |
| RabbitMQ, MinIO | usuário/senha próprios |
| Headlamp | token do ServiceAccount |

Problemas: senhas compartilhadas, sem trilha de "quem fez", revogar alguém exige mexer em 6 lugares.

### Opções avaliadas (provedor de identidade - IdP, auto-hospedado)
| | Keycloak | Authentik | Zitadel |
|---|---|---|---|
| Maturidade/comunidade | a maior, padrão de mercado | boa | boa, mais nova |
| Memória típica | ~0,7–1 GB (JVM) | ~1–1,5 GB (server+worker+Redis) | ~0,2–0,4 GB (Go) |
| Banco | PostgreSQL (já temos) | PostgreSQL (+Redis, já temos) | PostgreSQL |
| OIDC/SAML/grupos/papéis | completo | completo | completo |
| Integra com Java/Spring | excelente (adaptadores, doc) | boa | boa |
| Operação | mais configuração, muita documentação | UI amigável | simples, multi-tenant nativo |

O VPS tem 16 GB (uso atual ~3,3 GB), então **qualquer uma cabe**. Recomendação: **Keycloak** pela maturidade e por casar com o
backend Spring (resource server JWT); **Zitadel** se a prioridade for consumir pouca RAM.
Um IdP próprio é **mais um serviço crítico para manter** (backup do banco dele, atualizações de segurança, ele precisa estar no ar para logar).

### Como cada ferramenta se integra
| Ferramenta | Mecanismo | Esforço |
|---|---|---|
| Grafana | `auth.generic_oauth` (OIDC) com mapeamento de papel por grupo (`role_attribute_path`) | baixo |
| MinIO | OIDC nativo (`MINIO_IDENTITY_OPENID_*`) com política por grupo | baixo |
| RabbitMQ | plugin `rabbitmq_auth_backend_oauth2` | médio |
| Headlamp | OIDC (exige flags `--kube-apiserver-arg=oidc-*` no k3s + RBAC por grupo) | médio |
| Prometheus, Loki, painel, /documentation | não têm login próprio: **oauth2-proxy** + Traefik `forwardAuth` (substitui o BasicAuth) | baixo |
| Backend (site/PDV) | validar o JWT do IdP (resource server) para **staff**; claims `tenant_id` e `roles` mapeados para `UserRole`/permissões | **alto** |

### Plano em fases
1. **Fase A – ferramentas (sem tocar no backend):** subir o IdP, criar o realm `livraria`, grupos `admin-sistema` e `operador`,
   ligar Grafana, MinIO, Headlamp, RabbitMQ e oauth2-proxy (troca o BasicAuth). Resultado: um login para toda a operação.
2. **Fase B – equipe no backend:** o backend aceita o JWT do IdP para usuários de equipe; a tabela `users` vira espelho
   (provisionamento no 1º login) para manter a auditoria e o vínculo com filiais (`user_companies`). Permissões finas (`CATALOG_WRITE`...) viram papéis do IdP.
3. **Fase C – clientes (opcional):** mover as contas de clientes da loja para o IdP (cadastro, recuperação de senha, MFA). Só se houver ganho claro;
   mantê-las locais é aceitável e mais simples.
4. MFA obrigatório para administradores; fim da conta admin de desenvolvimento (já temporária: expira em 45 dias).

**Riscos:** o IdP vira ponto único de falha (mitigar: conta de emergência local no Grafana/Headlamp, backup do banco do IdP junto ao backup do cluster);
mudar o fluxo de login do backend exige testes de regressão e revisão de segurança; multi-tenant: um realm por tenant ou um realm com atributo `tenant_id`
(decidir antes da Fase B).

**Decisão necessária:** qual IdP (Keycloak/Zitadel/Authentik) e se a Fase C entra no escopo.

---

## 2. App próprio de alertas "sem depender de terceiros"

### Conclusão
**Viável, com uma ressalva**: o push com a tela bloqueada em celular **sempre** passa por Google (FCM) ou Apple (APNs) — nenhum app consegue
isso sozinho. Dá para ser independente de **serviços de mensagens de terceiros como o Telegram**, mas não da infraestrutura de push do sistema operacional.
O Alertmanager já entrega por *webhook*, então qualquer opção abaixo entra como um receptor novo, sem mudar regras.

| Opção | Independência | Esforço | Observações |
|---|---|---|---|
| **Telegram** (hoje) | baixa | mínimo | funciona em minutos; depende da Telegram |
| **ntfy** auto-hospedado | média | baixo | Android sem Google via UnifiedPush; no iPhone usa o relay do ntfy.sh só para "acordar" o app (sem o conteúdo) |
| **PWA próprio com Web Push (VAPID)** | média | médio | nós hospedamos e controlamos o conteúdo; a entrega passa pelo serviço do navegador/Apple/Google; iOS ≥ 16.4 só com o PWA instalado |
| **E-mail (SMTP)** | média | baixo | exige um servidor de e-mail confiável (entregabilidade); bom como segunda via |
| **SMS por modem GSM USB** (servidor de casa) | **alta** | médio | só depende da operadora; ideal para alertas críticos |

### Recomendação
1. Manter o **Telegram agora** (ver `ADMIN.md` §12.2).
2. Construir o **alert-hub** próprio no servidor de casa: recebe o webhook do Alertmanager, guarda o histórico, mostra uma página (PWA) com alertas ativos
   e envia push (Web Push) + e-mail + SMS (se houver modem). Hospedar **fora do VPS** é o ponto central: se o VPS cair, o alerta ainda sai.
3. **Vigia externo**: feito em `deploy/vigia/` (ver `ADMIN.md` §12.4). Testa a API e a loja de fora do VPS. O `Watchdog` ainda não é verificado de fora:
   o alert-hub do item 2 pode assumir isso, ao receber o `Watchdog` e avisar quando ele parar de chegar.
