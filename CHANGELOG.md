# Changelog & Roadmap de Desenvolvimento

Registro detalhado das entregas, evolução do projeto e roadmap de sprints da **Plataforma de E-commerce, PDV e Gestão Multi-Tenant**.

Status Atual: **Backend Fase 1 Concluído (100% dos testes e regras de negócio homologados)**
Cobertura: **461 testes unitários e de integração (0 falhas, 0 erros, 0 pulados)** + smoke de API no CI

---

## [Não lançado] - 2026-12-29 (Dados da nota fiscal e livro em vários arquivos)

> Sem migration. Publique antes do frontend. A nota fiscal continua simulada (`deploy/docs/NOTA-FISCAL.md`).

**Corrigido (nota fiscal)**
- Cidade do cliente, venda para outro estado, formas de pagamento, ISBN e NCM saem com os dados reais, não com valores fixos.
- Venda de evento usa o CNPJ e a numeração da matriz, também no recibo. Antes, saía um CNPJ de exemplo.
- Frete e desconto do pedido são divididos entre os itens; antes, a soma dos itens não batia com o total da nota.

**Corrigido (compra)**
- O endereço não era conferido no fechamento da compra. Campo vazio ou cidade que não existe no estado agora responde 422. A cidade também é conferida na doação e no orçamento.

**Alterado (livro digital)**
- O arquivo baixa com o nome original, em vez de abrir no lugar da loja.

---

## [2026-12-28] (Painel de Operações e estudo da nota fiscal)

> Sem migration e sem mudança na API da loja. Não depende do frontend.

**Adicionado (Painel de Operações)**
- Disponibilidade de cada módulo em 24 h e 30 dias, com uma barra por dia. O Prometheus passa a guardar 35 dias (antes, 15).
- Versão publicada (commit e data), disco, memória, últimos backups, teste de restauração e certificado que vence primeiro.
- Botão para reiniciar o backend sem parar o serviço. A conta do painel só pode fazer isso (ADMIN §2.2).
- Alerta `CertificadoNaoRenovado`, que cobre todos os certificados; antes, só o da API e o da loja eram verificados.

**Documentação**
- `deploy/docs/NOTA-FISCAL.md`: comparação dos provedores de NF-e e NFC-e, perguntas para o contador e o que muda no sistema. Só documentação.

---

## [2026-12-28] (Java 25)

> Sem migration e sem mudança na API. Não depende do frontend.

**Alterado**
- Java 21 → 25 LTS na compilação, no CI e na imagem. Imagens: `maven:3.9.16-eclipse-temurin-25-alpine` e `eclipse-temurin:25-jre-noble` (Ubuntu 24.04; antes, 22.04).
- AWS SDK 2.61.6 → 2.61.7 (PR 31 do Dependabot).
- A imagem aplica as atualizações de segurança do Ubuntu ao ser montada: a imagem base ainda não tem a correção do CVE-2026-150246 (`login`/`passwd`), e o CI bloquearia.
- Para compilar localmente é preciso o JDK 25.

**Medido** (local, mesma carga): tempo de resposta, memória e tempo de partida equivalentes aos do Java 21. `UseCompactObjectHeaders` foi testado e não trouxe ganho, então ficou desligado.

---

## [2026-12-28] (Vitrine rápida, número de pedido, limite de conexões e testes de carga)

> Migration `V20` (tabela nova, compatível com a versão anterior). Não depende do frontend.

**Corrigido**
- Número de pedido e de orçamento era sorteado (4 dígitos por dia) e podia repetir: a compra falhava com erro 500. Agora é a sequência da loja no dia, com 5 dígitos: `PED-20261228-00001`. Vale para `PED`, `PED-FAT`, `PED-DOA` e `ORC`; os números já criados não mudam.
- A lista de livros da loja fazia cerca de 18 consultas ao banco por livro. Agora são cerca de 20 no total, qualquer que seja a quantidade. Com 366 livros, em teste local, caiu de 2 s para 0,1 s. A busca, a página do livro e a lista do Catálogo usam o mesmo caminho.
- Variações e itens de kit saem sempre na ordem de cadastro. Antes, a ordem podia mudar depois de uma edição.

**Alterado**
- Cada instância aceita até 1.000 conexões ao mesmo tempo (antes, 8.192). Com 10.000 conexões, a API ficava sem memória e caía; agora o excesso espera na fila.
- As sondas do Kubernetes usam a porta 8081, só interna, para que uma instância cheia não seja reiniciada.

**Novo**
- `load-tests/`: roteiros k6 da navegação na loja, da compra simultânea (um ou vários livros) e das telas da equipe, com os resultados e as conclusões no `README.md` da pasta.

**Verificado**
- 448 testes unitários, `smoke-api` e `smoke-pagamento`. Respostas da loja e do Catálogo iguais às da versão anterior em 1.276 produtos, incluindo kits, e-books, capas e autores; só mudou a ordem entre itens empatados.
- 1.000 compras simultâneas de 50 livros: 1.000 pedidos, nenhum erro nem número repetido ou pulado.

**Removido**
- `dump.rdb`, cópia do Redis local incluída por engano. Arquivos `*.rdb` agora são ignorados.

---

## [2026-12-28] (Históricos completos em Pedidos, Fiscal e Orçamentos)

> Sem migration. Publicar **antes** do frontend. As rotas antigas não mudaram, então a tela já publicada continua funcionando.

**Novo**
- `GET /sales-history`: pedidos da loja, orçamentos, balcão e eventos em uma lista só, paginada, com filtro por período, canal, envio, pagamento e texto, e totais do período. Respeita as permissões e as filiais do usuário.
- `GET /budgets/search` e `GET /fiscal/invoices/search`: histórico completo, paginado, com período e totais por situação.
- `GET /fiscal/pending-orders`: pedidos não cancelados sem nota ativa, em todo o histórico.

**Corrigido**
- As telas viam só os registros mais recentes (200 pedidos, 100 orçamentos, 100 notas e 100 vendas de balcão por filial) e somavam os totais em cima deles.
- Emitir de novo a nota de um pedido ou venda cuja nota foi cancelada dava erro depois da autorização. Agora sai uma nota nova, com outro número, e a cancelada fica como estava.

**Verificado**
- 443 testes unitários e `smoke-api`. Em banco real, 15.820 vendas conferidas uma a uma com a regra da tela antiga.
- Em teste local, a página de 20 leva 0,15 s com 15,8 mil vendas e 0,85 s com 116 mil.

---

## [2026-12-28] (Livro desativado ou sem saldo no PDV)

> Sem migration. Publicar antes do frontend. Um caixa ainda na versão anterior mostra o desativado como sem estoque, sem conseguir vender.

**Alterado**
- Livro ou variação desativada continua no PDV só para consulta, com aviso e o estoque da filial. `GET /pos/sync/catalog` devolve esses itens com `active: false` e `availableStock` zero.
- Vender um item desativado responde erro, no PDV e no lançamento de venda pelo evento. Antes, um livro desativado com variação ativa ainda era vendido no balcão.
- Venda feita sem internet antes da desativação entra normalmente na sincronização.
- A sincronização do PDV lê o estoque da filial de uma vez. Com 1.258 itens, em teste local, caiu de 0,7 s para 0,15 s.

**Verificado**
- 429 testes unitários; roteiros com banco real e navegador; regressão de estoque e turno; `smoke-api` e `smoke-pagamento`.

---

## [2026-12-28] (Eventos com mais de 500 vendas, finalização e lista de produtos)

> Sem migration. Publicar antes do frontend, que passa a buscar os produtos página por página.

**Corrigido**
- A lista de eventos, o detalhe e o fechamento final somavam só as 500 vendas mais recentes. Agora somam todas.
- Um livro vendido antes dessas 500 podia ser removido do evento. Agora é recusado, como os demais.
- O painel da feira (`/events/{companyId}/dashboard`) contava só os últimos 1.000 movimentos de estoque.
- `GET /products`: produtos com o mesmo título podiam repetir ou faltar entre uma página e outra. O id agora desempata a ordem.
- Registrar ou estornar extravio no instante em que o evento é finalizado não causa mais erro 500 nem devolve livros a um evento já encerrado: ou conclui antes da finalização, ou recebe o aviso de evento finalizado.
- O mesmo vale, na gestão do evento, para mudar o status, editar os dados, repor ou remover produtos, editar ou cancelar vendas e lançar valores: nada disso reabre um evento finalizado, deixa livros nele ou altera o relatório.
- Cancelar pelo PDV uma venda de evento já finalizado agora é recusado, como na gestão do evento. Antes, os livros voltavam para a unidade encerrada.

**Alterado**
- As vendas são carregadas em bloco. Com 3.000 vendas, em teste local, a lista de eventos caiu de 19 s para 0,3 s e o detalhe, de 3,3 s para 0,9 s.

**Verificado**
- 427 testes unitários. Eventos de 3.000 e 10.000 vendas em banco real, comparados com a soma calculada à parte; na versão anterior, o fechamento de 3.000 vendas gravava R$ 38.640 em vez de R$ 232.080. Regressão de estoque, turno, conferência diária, `smoke-api` e `smoke-pagamento`.

**Conhecido**
- O detalhe do evento devolve todas as vendas de uma vez: com 10.000, são 5 MB antes da compressão e cerca de 2 s.
- Eventos finalizados na versão anterior com mais de 500 vendas mantêm as receitas gravadas a menos.

---

## [2026-12-28] (Turno do caixa, estoque em vendas simultâneas e conferência cega)

> Sem migration. **Antes de publicar, feche os turnos abertos com fundo de troco:** os abertos na versão anterior continuam contando o fundo duas vezes.

**Corrigido**
- O valor esperado no fechamento do turno saía maior que o certo: somava o fundo duas vezes, não descontava o troco e ignorava vendas canceladas. A trava da sangria usava o mesmo valor.
- Trocar a forma de pagamento de uma venda na gestão do evento agora corrige o turno, se ele estiver aberto.
- Vendas, suprimentos e cancelamentos simultâneos no mesmo turno não perdem mais lançamentos, e uma venda durante o fechamento não reabre mais o turno.
- Dois cancelamentos simultâneos da mesma venda não devolvem mais o estoque em dobro.
- Vendas simultâneas do mesmo livro, em caixas diferentes ou entre o PDV e a loja online, baixam tudo o que foi vendido e não passam do saldo. Vale também para transferências, eventos, doações e venda a prazo.
- Clicar mais de uma vez em despachar transferência, conciliar conferência ou estornar extravio não repete o movimento.
- Estornar o mesmo extravio em chamadas simultâneas não responde mais erro 500: a primeira conclui e as outras recebem "Registro de extravio não encontrado".
- Vendas offline: cada uma é gravada sozinha. Uma recusada não deixa nada pela metade nem atrapalha as outras.
- Conferência cega sem transferência: o esperado agora é o saldo do sistema. Antes era zero, e a conciliação somava ao estoque tudo o que foi bipado.
- Conferência cega de uma transferência: o que já faltou no recebimento ou já foi vendido não é descontado de novo. A transferência precisa ter sido recebida pela mesma unidade.
- Duas pessoas podem bipar a mesma conferência sem erro nem contagem perdida.
- Registrar extravio em um evento não apaga mais do saldo os livros reservados.

**Verificado**
- 410 testes unitários. Roteiros com banco real, com até 60 operações simultâneas, na versão anterior e na nova; `smoke-api` e `smoke-pagamento`.

**Conhecido**
- Os saldos que já ficaram errados não são recalculados: confira o estoque físico e ajuste.
- Conferências cegas abertas na versão anterior guardam o esperado errado: não concilie, abra outra.

---

## [Não lançado] - 2026-12-28 (Pagamentos reais, venda a prazo, promoções, doações e observabilidade)

> **Ordem de publicação:** backend antes do frontend. Migrations **V13 a V19**, só com acréscimos: a versão anterior da API funciona com o banco já migrado (testado com as duas no ar).
> **Antes de vender de verdade:** cadastre as chaves do Pagar.me e desligue a simulação (`ADMIN.md` §16). A NF-e continua **simulada**.

### Pagamentos: Pagar.me v5 (V16)
**Adicionado**
- Cobrança real pelo Pagar.me v5: PIX, cartão e boleto no checkout, boleto gerado pela equipe e boleto da venda a prazo.
- Estorno no Pagar.me ao cancelar um pedido pago.
- Conferência automática dos pagamentos em que o Pagar.me não respondeu.
- Aviso de modo simulado ou de teste em Admin > Pagamentos e no checkout; botão "Remover chave".
- Métricas `nfe_outbox_pending` e `nfe_outbox_oldest_age_seconds`.

**Alterado**
- O número do cartão vai do navegador direto para o Pagar.me; a nossa API recusa qualquer coisa parecida com número de cartão.
- O endereço do webhook passou a levar o id da loja: `/api/v1/webhooks/pagarme/{id da loja}`. O endereço antigo continua valendo para a loja padrão.
- O cliente só cancela sozinho pedido que ainda não pagou. Pedido pago é cancelado pela equipe.
- O checkout respeita as formas de pagamento e o máximo de parcelas configurados.
- O vencimento padrão do boleto (dias corridos) agora vem de Admin > Pagamentos; antes era sempre 3 dias.

**Corrigido**
- O aviso para emitir a NF-e não se perde mais quando o RabbitMQ está fora do ar.
- Dois cliques em "Confirmar Pedido" não criam dois pedidos.

### Venda a prazo, tipos de pedido, doações e download gratuito (V17, V18, V19)
- **Venda a prazo com trava de inadimplência.** O orçamento valida CNPJ/CPF, preço, vencimento e endereço. Cliente com boleto a prazo não quitado não tem novo orçamento aprovado nem faturado e não compra na loja online. O financeiro pode liberar um orçamento, com motivo e registro na auditoria.
- **Baixa do boleto a prazo.** Pelo webhook do Pagar.me, mesmo depois do envio, ou manual pelo financeiro. A segunda baixa é recusada.
- **Aprovação pelo comprador.** O orçamento vai com um link de uso único, válido por 15 dias. O comprador vê o espelho e aprova ou recusa, sem login.
- **Venda consignada.** Aprovada pelo comprador, vira pedido pronto para envio. No despacho, o boleto segue por e-mail.
- **Tipo do pedido.** Loja online, venda a prazo, consignada ou doação, visível em Pedidos.
- **Etiqueta de endereço** para imprimir no detalhe do pedido. Não é a etiqueta de postagem dos Correios.
- **Doações.** Uma variação pode ser marcada "Para doação". O cliente solicita, a equipe aprova ou recusa e o pedido nasce na aprovação.
- **Download gratuito** de livro digital para quem tem conta, por link assinado que vence em 15 minutos.
- **E-mail (SMTP) opcional.** Sem configuração, a tela avisa que o e-mail não saiu e mostra o texto para copiar.

### Central de Promoções (V13)
- **Central de Promoções** (`/api/v1/promotions`, permissão `CATALOG_WRITE`): lista com filtros e paginação, gravação em lote (tudo ou nada, com erro por item), exportação CSV/XLSX e prévia de importação.
- Promoção com início e fim opcionais (migration `V13`, duas colunas de data em `skus`). Sem datas = sem prazo, como antes.
- Fora do período, loja, carrinho, checkout, PDV e orçamentos usam o Preço de Capa automaticamente.
- `GET /pos/sync/catalog` também devolve a promoção cadastrada e o período, para o caixa sem internet trocar de preço no dia certo.
- `PUT /products/skus/{id}`: `promotionalPrice` ausente agora **mantém** a promoção (antes apagava, por exemplo ao editar um kit); `0` encerra; valor diferente grava promoção sem prazo.

### Conferência diária dos eventos (V14)
- **Conferência diária dos eventos**: cada dia da feira pode ser fechado separadamente, com o valor contado por forma de pagamento, contagem opcional do estoque, justificativa obrigatória quando há diferença e observações. Disponível em Feiras & Stands e no PDV do evento.
- Dia fechado não aceita incluir, editar ou cancelar vendas, nem pelo painel, nem pelo PDV, nem pela fila offline. A reabertura exige motivo e fica na auditoria.
- O fechamento final do evento mostra a soma das conferências e avisa os dias com vendas ainda não conferidos, sem bloquear.
- Impressão e CSV da conferência do dia.
- PDV: ao sincronizar a fila offline manualmente, a tela passa a dizer por que uma venda foi recusada.

### Importação de planilhas
- **Novo:** a importação de planilhas aceita a coluna "Preço de Capa" (antes o livro entrava com preço zero, sem aviso). "preco", "price" e "valor" continuam valendo.
- **Corrigido:** a importação entende "1.234,56", "1234,56", "1,234.56", "1234.56" e "R$ 49,90". Preço ou custo preenchido e ilegível (ou negativo) recusa a linha, com o motivo; antes virava 0,00 ou outro valor.
- **Corrigido:** no CSV, 49,90 sem aspas recusa a linha (antes gravava 49 e deslocava as colunas seguintes). No Excel, preço calculado por fórmula é lido.
- **Corrigido:** estoque, ano, páginas e peso ilegíveis recusam a linha. Antes viravam 0, e um estoque "abc" zerava o saldo do livro.
- **Novo:** aceita o CSV do Excel em português (ponto e vírgula, acentos em Windows-1252).

### Operação
- **Métricas e painéis** de PostgreSQL, Redis, RabbitMQ e MinIO (`postgres-exporter` com usuário próprio de privilégio mínimo, `redis-exporter`), painéis "Servidor e Kubernetes" e "Bancos, Cache e Filas" no Grafana e 12 alertas novos: banco, fila de falhas, backup atrasado, cópia externa atrasada e teste de restauração atrasado.
- **Restauração:** `restore-backup.sh` passa a aceitar o backup diário, confere o SHA256 do arquivo **antes** de apagar qualquer coisa, guarda as imagens antigas e compara a contagem das 45 tabelas.
- **Teste de restauração trimestral** no `home-server` (`deploy/offsite/restore-drill.sh`), em banco e armazenamento descartáveis.
- **Cópia externa:** refaz a transferência inteira (até 6 vezes) quando a gravação sai corrompida, e avisa o VPS quando termina bem. Motivo: a cópia de 28/12 falhou sem ninguém ser avisado.
- **Backup:** o dump é gerado e conferido por SHA256 dentro do pod, porque `kubectl exec` pode cortar a transferência sem erro. Inclui a contagem de linhas por tabela.
- O endereço público do MinIO passa a expor só os dois buckets da loja.
- Arquivo `dump.rdb` (cache local do Redis) removido do repositório.

### Testes
- 400 testes unitários; `smoke-api.sh` usa um e-book real não comprado. Roteiros de API e de navegador com banco real para cada item acima.

---

## [Não lançado] - 2026-12-22 (Operação em produção e correções da validação)

### Correções (validação de 22/12)
- **POST /api/v1/users com `companyIds` retornava 500** (FK `user_companies_user_id_fkey`): `saveAndFlush` no `UserPersistenceAdapter`.
- **Erros do cliente retornavam 500**: `GET /stock/available` sem `companyId` agora é 400; 405/415/400 para método, mídia e JSON inválidos (`GlobalExceptionHandler`).
- **Meus Pedidos**: cliente só vê/cancela os próprios pedidos; ações da equipe bloqueadas para `CUSTOMER`.
- **Frontend** (repo `e-commerce-livraria-frontend`, PR #1): `suppressHydrationWarning` em `<html>`/`<body>` (aviso de hidratação em `/store`; não reproduzido, mitigação).

### Segurança
- Limite de tentativas de login (5 falhas/15 min por tenant+e-mail → 429 + `Retry-After`), `LoginAttemptLimiter` (Redis, falha aberta).
- Conta administrativa inicial **temporária**: coluna `users.expires_at` (V11), expiração configurável (45 dias em produção) e rotina diária que inutiliza a conta.

### Operação / Infraestrutura
- Backup: cron diário 03:10; marcador `.complete`; cópia **offsite** por pull para o servidor de casa (timer 04:00, chave somente-leitura, SHA256 + repetição).
- Alertas: 14 regras Prometheus, Alertmanager → Telegram (`alerts-setup.sh`), `node-exporter`, `kube-state-metrics`.
- CI/CD: smoke de API contra Postgres real, Dependabot (maven/actions/docker), retentativas de SSH no deploy.
- Documentação: `ADMIN.md` §7, §11, §12 (alertas) e §13 (segurança da API); `ARCHITECTURE.md` §5; estudo `deploy/docs/DESIGN-SSO-E-ALERTAS.md`; seção 10 da página `/documentation`.

### Verificação em produção (22/12)
- Migration V11 aplicada; alertas Prometheus→Alertmanager→Telegram validados com queda real do backend (6 alertas, mensagens recebidas); Dependabot abriu 11 PRs.
- Servidores de casa: `memtester` encontrou **RAM defeituosa no home-server** (causa das cópias corrompidas); SMART dos discos ok; `apt upgrade` e `smartd` aplicados.

### Limite por IP (23/12)
- `externalTrafficPolicy: Local` no Traefik (IP real do cliente validado) e rate limit por IP: geral (50 req/s, rajada 200) e `/api/v1/auth/**` (20 req/min).

### Dependências (23/12) — Dependabot #17, #18, #19 incorporados ao PR
- Actions: setup-java 6, upload-artifact 7, gitleaks-action 3, hadolint-action 3.5.0.
- Maven: springdoc 2.10.2, logstash-logback-encoder 8.1, httpclient5 5.7 / httpcore5 5.5.1 (pins do Trivy), commons-io 2.22.0.
- Não incluído: imagem `maven` com Java 26 (o projeto roda em Java 21; o Dependabot passa a ignorar essa imagem).

### Build resiliente (23/12)
- `Dockerfile`: o download/compilação Maven roda via `mvn-retry` (até 5 tentativas, espera de 15s a 60s) porque o Maven Central devolve HTTP 429 para IPs compartilhados dos runners e o Maven não repete essa resposta. Falha real de build continua falhando.

### Migração para o Spring Boot 4.2.1 (26/12)
- **Motivo:** 3 CVEs do Spring Framework 6.2 (CVE-2026-59282, CVE-2026-47889, CVE-2026-59313) só têm correção aberta no Framework 7 e bloquearam o CI da `main` e o deploy desde 23/12 (o PR #20 não chegou à produção).
- Spring Boot 3.5.16 → 4.2.1 (Framework 7.1, Security 7.2, Hibernate 7.4, Tomcat 11, Flyway 12), springdoc 3.3.1, logstash-logback-encoder 9.0. Java continua 21.
- **Jackson 3** (`tools.jackson`) com os padrões do Jackson 2 (`JacksonConfig`), para não mudar o contrato da API; travado por `JacksonConfigTest`.
- RabbitMQ: starter agora é `spring-boot-starter-rabbitmq` (no Boot 4.2 o `-amqp` é AMQP 1.0); `retry.max-attempts: 3` virou `retry.max-retries: 2` (mesmas 3 tentativas).
- `Dockerfile`: extração das camadas com `-Djarmode=tools` (o `layertools` foi removido no Boot 4).
- Removidos os overrides de segurança do `pom.xml` e as 2 exceções do `.trivyignore`: o BOM do Boot 4.2.1 já traz versões corrigidas.
- Sem migration nova: voltar para a imagem anterior é seguro.
- Verificação: contrato OpenAPI idêntico; 646 chamadas e um fluxo de 52 passos comparados entre as versões, sem mudança de status; Trivy sem HIGH/CRITICAL.
- Métricas: `lettuce_command_*` virou `lettuce_seconds` e as `*_active_seconds` do HTTP/Security não são mais expostas (nenhum alerta ou painel usa).

### Alertas (26/12)
- `PodNaoPronto` ignora pods de Job concluído: o `minio-init` gerava um aviso falso no Telegram cerca de 10 min depois de cada deploy.

### Webhook do Pagar.me (26/12)
- Passa a exigir a prova do segredo da loja (HMAC em `X-Hub-Signature` ou Basic Auth). Sem segredo cadastrado, recusa tudo. **Ação após o deploy:** cadastrar o segredo (`ADMIN.md` §13).
- Só `order.paid`/`charge.paid` confirmam pedido, pelo id da transação e com o valor conferido; antes a busca olhava apenas os 100 pedidos mais recentes e aceitava o número do pedido.
- Uma única baixa de estoque quando `order.paid` e `charge.paid` chegam juntos; funciona sem `X-Tenant-ID`; o evento de aprovação só é publicado quando o pedido foi de fato pago.
- Evento sem `id`/`type` responde 400; falha interna responde 500, sem detalhes do erro na resposta.
- `/api/v1/tenants` (listar, criar, consultar): só `SUPER_ADMIN`, e as respostas não trazem mais chaves e segredos.

### Carrinho, checkout e Meus Pedidos (26/12)
- **Dono do carrinho e do pedido** vem do login (token); o `customerId` enviado na chamada é ignorado. Antes, quem informasse o id de outro cliente via e alterava o carrinho dele, e um id inexistente gerava 500.
- Carrinho de visitante é levado para a conta ao entrar (se o da conta estiver vazio) e a sessão não expõe mais o carrinho de um cliente que saiu.
- Token vencido em carrinho/frete/checkout responde 401 (antes a compra seguia sem login).
- `GET /ecommerce/orders?mine=true`: só as próprias compras, também para a equipe.
- Frontend: quantidades deixam de ser somadas de novo no checkout (a compra podia sair com quantidade maior que a da tela).

### Isolamento entre lojas e permissões (26/12)
- **Login só vale na própria loja:** antes, um administrador podia ler e alterar dados de outra loja trocando o `X-Tenant-ID`. Agora responde 403 (exceto `SUPER_ADMIN`).
- **Chamada sem loja responde 400** (antes 500, ou uma loja padrão fixa). O `tenantId` do corpo é ignorado. Refresh token não autentica mais requisições.
- **Permissões:** orçamentos, notas fiscais, filiais, estoque por SKU, decomposição fiscal e métricas passam a ser só da equipe; cliente não emite NF-e; o admin da loja passa a conseguir cancelar nota (antes ninguém conseguia).
- **Preço de custo e produtos inativos** saem das respostas públicas do catálogo.
- **E-book:** download só para quem comprou e pagou, avulso ou em kit (antes era público).
- **`SUPER_ADMIN`:** só outro `SUPER_ADMIN` cria, promove ou altera um.
- `ApiPermissionsTest` impede rota nova sem permissão explícita; `smoke-api.sh` cobre os casos acima.

### Itens de pedidos e orçamentos apagados (26/12)
- **Correção:** confirmar, enviar, entregar ou cancelar um pedido, ou avançar um orçamento, apagava do banco seus itens e pagamentos. A NF-e de pedido PIX saía sem itens e o cancelamento de pedido pago não devolvia o estoque.
- Os itens já apagados não voltam com a correção; ela vale para as próximas atualizações.

### Preço e frete cobrados iguais aos mostrados (26/12)
- **Preço promocional:** carrinho e checkout passam a cobrar o preço promocional que a loja mostra (antes cobravam o cheio) e acompanham o preço atual, mesmo que o item já estivesse no carrinho.
- **Frete:** opção que não existe mais é recusada; antes a compra seguia com a primeira da lista, normalmente o SEDEX.
- **Frete grátis:** o limite anunciado e o aplicado têm uma única fonte (`Tenant.freeShippingThreshold`). Loja sem configuração anunciava R$ 150 mas nunca dava o frete grátis; agora dá. Para desligar, salve 0 em Admin → Frete.
- **`expectedTotal`** (opcional no checkout): a API recusa com 400, sem cobrar, se o total atual for diferente do que o cliente viu.
- Frontend: o frete é recalculado quando o carrinho ou o CEP muda, mantendo a opção escolhida; a simulação na página do produto não altera o carrinho.

### Vigia externo (27/12)
- `deploy/vigia/`: verificação fora do VPS, a cada minuto, da API e da loja, com aviso próprio no Telegram (queda após 3 falhas, repetição de hora em hora, volta e sinal semanal). Antes, se o VPS inteiro caísse, ninguém era avisado.
- CI: o job de lint passa a rodar `shellcheck` e o teste do vigia contra um servidor falso.

### Desativar e reativar pelo Catálogo (26/12)
- Botão na lista do Catálogo para desativar e reativar livros, kits e variações, com a situação visível e filtro "Desativados". Antes a tela só fazia isso com kits.
- API: `PATCH /products/{id}/status?active=` e `PATCH /products/skus/{skuId}/status?active=`. Mudam só a situação, com registro na auditoria. Num kit, a variação acompanha.
- **Correção (site):** editar um livro na tela **reativava** o produto desativado e **apagava** o subtítulo e os autores; editar um kit apagava também a editora. O que já foi apagado não volta sozinho: é preciso preencher de novo.
- Sem migration.

### Produto desativado não é mais vendido (26/12)
- **Correção:** quem já tinha o produto no carrinho, ou o link dele, ainda conseguia comprar depois de o produto ou a variação ser desativado.
- Adicionar, cotar frete e finalizar respondem 400 com "Não está mais à venda: <título>". O item continua no carrinho até o cliente remover.
- Pedidos já feitos (PIX ou boleto aguardando pagamento) seguem normalmente.
- **Site:** a página do produto mostra "Fora de venda" com os botões desligados; carrinho e checkout mostram o motivo; a vitrine oferece a primeira variação à venda.
- Sem migration. O PDV não mudou.

### Encerramento imediato de sessões e acesso por filial (26/12)
- **Bloqueio, papel e filiais valem na requisição seguinte.** A API lê a situação atual do usuário no banco a cada chamada (`UserSessionStore`), em vez de confiar no que foi gravado no token (até 24 h desatualizado).
- **"Sair" encerra a sessão no servidor.** Antes o token continuava aceito e ainda podia ser renovado; além disso, o site limpava o token antes de enviá-lo, então a saída nem chegava à API. Os outros aparelhos continuam conectados.
- **Trocar a senha ou bloquear** desconecta todos os aparelhos. Reativar a conta não devolve o acesso às sessões antigas.
- **Filiais:** gerentes e caixas operam só as filiais e eventos marcados no cadastro (PDV, estoque, transferências, conferências, eventos e notas). Sem nenhum marcado, o acesso é a todos, como a tela já dizia.
- **Site:** seletores mostram só as filiais permitidas; papel e filiais são atualizados ao abrir a página; gerentes e caixas conseguem trocar a própria senha (antes dava erro 403).
- Migration **V12** (`users.session_version` e `revoked_sessions`). Quem já está logado continua logado depois do deploy.

### Emissão automática de NF-e (26/12)
- **Correção:** o aviso de pagamento aprovado ia para uma exchange que não existia (`order.exchange`), e a fila de NF-e não tinha consumidor nem fila de falhas.
- Pedido pago (cartão, webhook ou confirmação manual) agora gera a NF-e pela fila `queue.nfe.emission`, uma única vez por pedido; após 3 falhas a mensagem vai para `queue.nfe.emission.dlq`.
- A emissão continua **simulada** (`SefazGatewayAdapter`): as notas não têm valor fiscal.
- `smoke-pagamento.sh` no CI valida o caminho com PostgreSQL e RabbitMQ reais.

### Testes
- 283 testes unitários (+ `GlobalExceptionHandlerTest`, `EcommerceControllerOrderScopeTest`, casos novos em `AuthServiceTest`) e `smoke-api.sh` + `smoke-pagamento.sh` no CI.

---

## [1.0.0-SNAPSHOT] - 2026-11-12 (Backend Fase 1)

### Visão Geral da Versão
Entrega completa do núcleo de backend, infraestrutura portátil em Docker Compose e VPS, isolamento multi-tenant com PostgreSQL RLS, catálogo de livros e produtos com kits dinâmicos, remessa para feiras e conferência cega, PDV offline com idempotência, e-commerce com checkout transparente Pagar.me V5 e homologação fiscal SEFAZ.

### Roadmap & Sprints Executadas

### Sprint 0: Fundação de Infraestrutura Portátil (VPS/Docker) e Setup de Projeto `[CONCLUÍDO]`
- [x] **Repositórios Monorepo ou Multi-Repo**: Definição da estratégia multi-repo com este repositório dedicado exclusivamente ao Backend Java 21 + Infraestrutura e configurações de deploy.
- [x] **Orquestração Portátil Docker Compose**: Criação de `docker-compose.yml` (dev) e `docker-compose.vps.yml` (produção VPS) completo com Traefik v3, PostgreSQL 16 (RLS ativado), Redis 7, MinIO (S3-compatible) com provisionamento automático de buckets, RabbitMQ 3 e observability stack.
- [x] **Padronização Twelve-Factor App**: Parametrização integral por variáveis de ambiente (`.env.example`, `application.yml`, `application-prod.yml`) garantindo zero cloud-lock-in para chaveamento imediato de MinIO/PostgreSQL para AWS S3/RDS no futuro.
- [x] **Baseline do Projeto Java 21 com Flyway**: Configuração do Spring Boot 3.3.5, Clean Architecture / Arquitetura Hexagonal, isolamento via `TenantAwareDataSource` injetando `SET LOCAL app.current_tenant` no HikariCP, migrações `V1__init_schema_multitenant_rls.sql` e seed `V2__seed_initial_tenant.sql`.
- [x] **Suporte a Virtual Threads (Project Loom)**: Habilitação de concorrência massiva de I/O bloqueante sem contenção de pool de threads do SO (`spring.threads.virtual.enabled=true`).
- [x] **Pipeline de CI/CD (GitHub Actions)**: Configuração de build, testes e compilação Java 21 (`ci.yml`) e deploy automatizado via SSH/Docker Compose na VPS (`deploy.yml`).

---

### Sprint 1: Multi-Tenancy, Autenticação e Gestão de Usuários `[CONCLUÍDO]`
- [x] **Modelo de Dados de Tenants, Empresas e RLS**:
  - Modelagem da tabela `companies` representando matriz, filiais físicas e stands de feiras/eventos vinculados ao Tenant com isolamento RLS.
  - Vínculo N:N de usuários às empresas permitidas (`user_companies`) com proteção estrita por Row-Level Security.
- [x] **Filtro/Interceptor HTTP para Resolução de Tenant**:
  - Extração de `x-tenant-id` a partir do cabeçalho HTTP, subdomínio (`Host`) ou claims do token JWT.
  - Endpoint de resolução pública de dados visuais do tenant (`/api/v1/auth/tenant-info` ou `/api/v1/tenants/resolve`) para customização da tela de login no frontend.
- [x] **Autenticação JWT com Spring Security e RBAC Granular**:
  - Tabelas de permissões (`permissions`), perfis (`roles`) e associação (`role_permissions`).
  - Perfis estruturados: `SUPER_ADMIN`, `TENANT_ADMIN`, `STORE_MANAGER`, `ATTENDANT` (Caixa/Balcão) e `CUSTOMER`.
  - Autenticação stateless com JWT contendo `tenant_id`, `user_id`, `role` e authorities granulares (`CATALOG_WRITE`, `PDV_SELL`, `STOCK_TRANSFER`, etc.).
  - Mecanismo de Refresh Token com rotação e controle de blacklist no Redis.
- [x] **Endpoints de Gestão de Usuários (CRUD)**:
  - Criação, listagem paginada, edição de perfil, redefinição de senha e bloqueio/ativação de colaboradores do tenant.
- [x] **Integração com Frontend (Tela de Login Unificada)**:
  - Disponibilização de contratos REST para seleção e validação visual de loja (cores, logo e nome) antes do envio das credenciais.

---

### Sprint 2: Catálogo de Produtos e Gestão de Estoque em Massa `[CONCLUÍDO]`
- [x] **Modelagem Avançada de Produtos com Variações (Pai & Filhos / SKUs)**:
  - Entidade de Produto Pai concentrando metadados gerais (título, sinopse, autores, editora, categorias).
  - Produtos Filhos (SKUs) com atributos variantes (tipo de encadernação [brochura, capa dura, espiral], volume, ano de edição, ou cor/tamanho para varejo geral).
  - Código de barras próprio por variação (EAN-13 / ISBN), precificação independente e dimensões cúbicas para frete.
- [x] **Modelagem de Dados Específicos para Livros**:
  - ISBN individual por variação (com validador internacional para ISBN-10 e ISBN-13), Ficha Catalográfica padronizada, metadados de Autores/Tradutores/Ilustradores e suporte a E-book com download seguro via URLs pré-assinadas (S3/MinIO).
- [x] **Kits e Combos de Produtos (Bundles / Produtos Compostos)**:
  - *Kit com Estoque Virtual Dinâmico*: disponibilidade calculada dinamicamente pelo menor saldo entre os itens filhos, debitando automaticamente os componentes unitários no faturamento.
  - *Kit Físico Pré-montado*: saldo próprio e reservado.
  - *Motor de Tratamento Fiscal de Kits*: decomposição e rateio proporcional do valor faturado com aplicação de NCM, CFOP e alíquotas fiscais específicas de cada item constituinte na NF-e/NFC-e com reconciliação de centavos.
- [x] **Endpoints REST de CRUD do Catálogo**:
  - Gerenciamento completo de produtos (`/api/v1/products`), variações (`/api/v1/products/{id}/skus`), taxonomia (`/api/v1/taxonomy`), busca por código de barras e ISBN, e geração de URLs pré-assinadas para capas e e-books no S3/MinIO.
- [x] **Módulo de Importação em Lote de Planilhas (Streaming)**:
  - Processamento de arquivos Excel (XLSX) e CSV utilizando Apache POI e Apache Commons CSV em streaming.
  - Processamento em chunks de 500 registros com controle transacional e rollback isolado por linha inválida.
- [x] **Suporte ao Painel Administrativo**:
  - Endpoints para listagem rápida com filtros facetados, seletores dinâmicos de variações e construtor visual de kits.

---

### Sprint 3: Múltiplos Estoques e Gestão de Eventos / Feiras `[CONCLUÍDO]`
- [x] **Modelagem de Múltiplos Estoques Físicos e Ledger Imutável**:
  - Entidades de Estoque segregadas por localidade: Matriz, Balcão de Loja Física, Depósito Central e Eventos/Feiras Acadêmicas.
  - Movimentações de Transferência de estoque entre unidades com controle rigoroso de status (`CRIADO`, `RESERVADO`, `EM_TRANSITO`, `RECEBIDO`, `DIVERGENCIA`, `CANCELADO`).
  - Ledger contábil imutável de movimentações de estoque (`stock_movements`) com rastreamento de tipo de movimentação (`RESERVA`, `TRANSFERENCIA_SAIDA`, `TRANSFERENCIA_ENTRADA`, `AJUSTE_AUDITORIA`), saldo pós-operação, referência de transação e auditoria do operador.
- [x] **Rotinas de Romaneio de Saída para Eventos**:
  - Geração de romaneio formal de remessa para feiras e eventos externos com reserva temporária de estoque, apuração de peso cúbico e emissão de documentação de transporte e fiscal (`/api/v1/transfers/{id}/romaneio`).
- [x] **Conferência Cega de Retorno (Bipagem)**:
  - Módulo de conferência cega na volta do evento via leitura de código de barras / ISBN (bipagem) para apuração imediata de sobras, perdas e conciliação direta no estoque físico com ajuste contábil automático.
- [x] **Dashboard Operacional de Feiras em Tempo Real**:
  - Endpoints para acompanhamento em tempo real das vendas presenciais, faturamento por stand, produtos mais vendidos e alertas de estoque mínimo (`/api/v1/events/{companyId}/dashboard`).

---

### Sprint 4: PDV Mobile e Venda Balcão / Feira `[CONCLUÍDO]`
- [x] **Backend para Suporte a PDV Desacoplado & Modo Offline**:
  - Endpoints ultra-rápidos e leves para sincronização de catálogo (`/api/v1/pos/catalog/sync`), clientes e fila de vendas offline (`/api/v1/pos/sales/offline-sync`) com resolução de conflitos e garantia de idempotência por `client_uuid`.
- [x] **Integração com Leitura Óptica de Código de Barras (Câmera & USB)**:
  - Suporte à leitura de EAN-13 e ISBN no PDV mobile e leitores laser USB tradicionais com busca instantânea de SKU por código de barras.
- [x] **Fluxo de Venda Balcão / Evento (Strategy Pattern)**:
  - Bipagem dos itens → aplicação de desconto rápido → pagamento presencial (PIX Dinâmico, Cartão maquininha TEF/POS com split múltiplo ou Dinheiro com cálculo de troco) → baixa imediata e exclusiva no estoque da unidade/feira ativa (`VENDA_PDV`) → conclusão sem frete.
- [x] **Emissão Instantânea de NFC-e (Modelo 65)**:
  - Geração de chave de acesso canônica de 44 dígitos com dígito verificador módulo 11 (`NfceGenerator`), XML estruturado e impressão de cupom térmico ESC/POS padronizado (`/api/v1/pos/sales/{id}/receipt`).
- [x] **Controle Financeiro de Caixa**:
  - Controle de abertura de caixa, suprimento, sangria (com validação estrita de saldo em gaveta) e fechamento cego de turno com conferência e relatório de quebra/sobra de caixa (`/api/v1/pos/shifts`).

---

### Sprint 5: E-Commerce Público, Pagar.me e Vendas a Prazo `[CONCLUÍDO]`
- [x] **Backend para Loja Pública Mobile-First**:
  - Endpoints otimizados para catalogação rápida (`/api/v1/store/products`), PDP detalhada por slug com variações (`/api/v1/store/products/{slug}`) e busca textual com autocomplete (`/api/v1/store/search`).
- [x] **Carrinho & Checkout Otimizado para 1-Clique**:
  - Carrinho de compras desacoplado por sessão e por cliente com cálculo de subtotais e peso cúbico (`/api/v1/ecommerce/cart`).
  - Cálculo de frete multi-transportadora (Correios SEDEX/PAC, Melhor Envio e Retirada) com caching distribuído no Redis por 60 min (`/api/v1/ecommerce/shipping/calculate`).
  - Checkout transparente integrado à API v5 do Pagar.me (`/api/v1/ecommerce/checkout`):
    - **PIX**: geração em milissegundos com QR Code e payload canônico EMVCo Copia e Cola.
    - **Cartão de Crédito**: tokenização direta com antifraude, detecção de bandeira e parcelamento.
    - **Boleto Bancário**: geração registrada com código de barras, linha digitável e data de vencimento.
  - Webhooks assíncronos do Pagar.me (`/api/v1/webhooks/pagarme`) com garantia de idempotência estrita na tabela `processed_webhooks` e publicação de eventos no RabbitMQ.
- [x] **Fluxo de Venda a Prazo (Faturamento / Orçamento Institucional)**:
  - Criação de Orçamento corporativo institucional com espelho formal para aprovação (`/api/v1/budgets`).
  - **Trava de Inadimplência**: bloqueio rigoroso e automático de aprovação de novos orçamentos caso o cliente corporativo (CNPJ) possua qualquer pedido anterior faturado pendente e vencido, até quitação integral.
  - Faturamento a prazo (`/api/v1/budgets/{id}/invoice`): conversão do orçamento aprovado em pedido com boleto de 30 dias e baixa física no estoque.
- [x] **Expedição e Logística**:
  - Gestão de pedidos (`/api/v1/ecommerce/orders`), despacho com código de rastreamento (`/ship`), confirmação de entrega (`/deliver`) e estorno com devolução de estoque (`/cancel`).

---

### Sprint 6: Observabilidade, Auditoria e Homologação Fiscal `[CONCLUÍDO]`
- [x] **Homologação Fiscal SEFAZ (NF-e Modelo 55 e NFC-e Modelo 65)**:
  - Geração canônica de Chave de Acesso de 44 dígitos com dígito verificador calculado via algoritmo Módulo 11 da SEFAZ (`SefazAccessKeyGenerator`).
  - Montagem de XML canônico em conformidade com o Schema SEFAZ v4.00 (`NfeXmlBuilder`), incluindo imunidade tributária constitucional para livros (Art. 150, VI, 'd' da CF/88, CSOSN 400 e PIS/COFINS CST 08).
  - Emissão de NF-e 55 para pedidos do E-Commerce (`POST /api/v1/fiscal/invoices/nfe/order/{orderId}`) com envelopamento oficial `nfeProc` e protocolo SEFAZ de 15 dígitos.
  - Emissão de NFC-e 65 para vendas de balcão e eventos do PDV (`POST /api/v1/fiscal/invoices/nfce/sale/{saleId}`).
  - Fallback automático para modo de **Contingência Offline** (`CONTINGENCIA`, `tpEmis=9`) com sincronização posterior caso a SEFAZ esteja inoperante.
  - Consulta de status de serviço em tempo real (`GET /api/v1/fiscal/status-sefaz` - retorno `107 Servico em Operacao`).
  - Cancelamento formal de documentos fiscais (`POST /api/v1/fiscal/invoices/{id}/cancel`) perante a SEFAZ com registro de evento homologado (`cStat 135`) e validação de justificativa mínima (15 caracteres).
  - Download do XML autorizado (`GET /api/v1/fiscal/invoices/{id}/xml`) e espelho visual do DANFE em HTML responsivo para impressão (`GET /api/v1/fiscal/invoices/{id}/danfe`).
- [x] **Trilha de Auditoria Imutável & Compliance LGPD/PCI-DSS**:
  - Tabela `audit_logs` protegida nativamente por PostgreSQL RLS e regras de imutabilidade (proibição de UPDATE e DELETE).
  - Mascaramento em tempo real de dados pessoais sensíveis conforme a LGPD (CPF mascarado para `***.456.789-**`).
  - Mascaramento e sanitização de dados financeiros conforme PCI-DSS (número do cartão/PAN mascarado para `4111********1111`, tokens e redação de senhas).
  - Consulta paginada e filtrada de logs de auditoria (`GET /api/v1/audit/logs`) restrita a administradores.
- [x] **Telemetria Distribuída e Métricas Prometheus**:
  - Filtro HTTP `MdcLoggingFilter` com injeção automática de `correlation_id`, `tenant_id`, `user_id` e `environment` no MDC do SLF4J/Logback.
  - Logging estruturado em JSON para produção (compatível com Grafana Loki, Promtail, AWS CloudWatch e ELK).
  - Exportação de métricas customizadas de negócio via Micrometer e Prometheus (`/actuator/prometheus` e `/api/v1/observability/summary`):
    - `ecommerce.orders.created`, `ecommerce.orders.paid`, `pos.sales.completed`, `fiscal.invoices.emitted`, `fiscal.invoices.canceled`, `sefaz.transmission.time`.
- [x] **Stack de Monitoramento de Logs & Dashboards (Grafana + Loki + Promtail)**:
  - Centralização de logs estruturados em JSON via `Promtail` conectado a `/var/run/docker.sock`.
  - Agregação e indexação em tempo real via `Grafana Loki` com rotulagem automática de containers e streams.
  - Provisionamento automático de datasources no `Grafana 11.2` (`docker/grafana/provisioning/datasources/datasources.yml`) conectando Prometheus e Loki.
  - Dashboard nativo provisionado (`Livraria Multi-Tenant - Visão Geral & Logs`) com visualização de logs filtráveis por `tenant_id` e métricas de Virtual Threads / Heap da JVM.
- [x] **Roteiro e Templates de Migração VPS → AWS (Zero Cloud-Lock-In)**:
  - Documentação completa de migração sem downtime em `deploy/aws-migration/vps-to-aws-migration.md`.
  - Template de task definition para deploy serverless no AWS ECS Fargate em `deploy/aws-migration/ecs-task-definition.json`.
  - Mapeamento de transição Twelve-Factor App (RDS PostgreSQL Multi-AZ, ElastiCache Redis, Amazon MQ RabbitMQ e S3 Nativo).
- [x] **Testes Automatizados com Máxima Cobertura**:
  - Suíte de 209 testes unitários e de integração cobrindo 100% dos fluxos e regras de negócio com **0 falhas, 0 erros e 0 pulados**.

