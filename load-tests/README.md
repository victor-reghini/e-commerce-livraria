# Testes de carga (k6)

Medem quanto a API aguenta e se ela continua certa sob disputa. Não rodam no CI. Precisam do [k6](https://grafana.com/docs/k6/latest/set-up/install-k6/) 1.x.

| Roteiro | O que faz | Onde rodar |
|---|---|---|
| `loja.js` | Navegação pública: vitrine, página do livro, busca e configuração | local; em produção, só com pouca carga |
| `equipe.js` | Pedidos, Fiscal, Orçamentos, eventos e catálogo do PDV (só leitura) | local; em produção, só com pouca carga |
| `compra.js` | Muitos clientes comprando ao mesmo tempo, o mesmo livro ou vários (`LIVROS`). **Cria produto, estoque e pedidos** | só local (recusa outro endereço) |

```bash
BASE_URL=http://localhost:8080 ROTA=vitrine VUS=5 TOTAL=40 k6 run loja.js
```

```bash
BASE_URL=http://localhost:8080 CLIENTES=1000 ESTOQUE=300 k6 run compra.js
```

```bash
BASE_URL=http://localhost:8080 CLIENTES=1000 LIVROS=50 ESTOQUE=100 k6 run compra.js
```

```bash
BASE_URL=http://localhost:8080 EMAIL=<e-mail> SENHA=<senha> VUS=10 k6 run equipe.js
```

- `ROTA`: `vitrine`, `pagina`, `produto`, `busca`, `config` ou `navegacao` (padrão, mistura as outras: 10% vitrine).
- `compra.js`: `ESTOQUE` é a quantidade de cada livro.
- Carga fechada: `VUS` conexões simultâneas dividem `TOTAL` requisições. Carga aberta: `TAXA` requisições por segundo durante `DURACAO`.
- O k6 termina com erro se passar de 1% de falhas ou do p95 de `P95_MS` (padrão: 1.000 ms na loja e 2.000 ms na equipe).
- Em produção, o limite por IP (`deploy/k8s/app/ingress.yaml`) responde 429 acima de 50 requisições por segundo.
- **k6 na mesma máquina da API disputa CPU com ela.** Separe os núcleos (`taskset`) ou use outra máquina.

## Resultados de 28/12/2026

Ambiente local imitando **uma** instância de produção: 2 núcleos, heap de 1.075 MB e 15 conexões de banco, com PostgreSQL e Redis na mesma máquina e 874 livros ativos. Os números servem para comparar versões, não como promessa para a produção.

| Teste | Vazão | Mediana | p95 | Falhas |
|---|---|---|---|---|
| Configuração, 100.000 requisições, 1.000 simultâneas¹ | 1.914/s | 0,44 s | 1,32 s | 0 |
| Página do livro, 1.000 simultâneas | 316/s | 1,56 s | 5,65 s | 0 |
| Página do livro, 2.000 simultâneas | 632/s | 2,09 s | 6,65 s | 0 |
| Vitrine inteira, 5 simultâneas | 2/s | 2,28 s | 3,34 s | 0 |
| Vitrine inteira, 20 simultâneas | 2,2/s | 8,87 s | 10,77 s | 0 |
| Navegação misturada, 25 por segundo | 24/s | 0,01 s | 3,62 s | 0 |
| Telas da equipe, 10 simultâneas (cerca de 16 mil vendas) | 32/s | 0,19 s | 0,80 s | 0 |

¹ Com `SERVER_TOMCAT_MAX_CONNECTIONS=1000`; os demais, com a configuração de produção. A rodada de 1.000 veio antes da de 2.000, com a JVM ainda aquecendo.

**Vitrine depois da correção** (mesmo ambiente local, com mais dados por livro: capas, autores e sinopse)

| Teste | Antes | Depois |
|---|---|---|
| Comandos SQL para 366 livros | 6.623 | 22 |
| Vitrine inteira, 5 simultâneas (mediana) | 2,28 s | 0,35 s |
| Vitrine inteira, 20 simultâneas (mediana) | 8,87 s | 0,78 s |
| Vitrine inteira, vazão com 20 simultâneas | 2,2/s | 23/s |
| Navegação misturada (p95) | 3,62 s a 25/s | 0,07 s a 50/s |

**Produção, antes da correção** (366 livros, medida de fora, pela internet)

| Teste | Mediana | p95 | Falhas |
|---|---|---|---|
| Configuração, 1 por vez | 0,04 s | 0,06 s | 0 |
| Página do livro, 40 por segundo | 0,06 s | 0,28 s | 0 |
| Vitrine inteira, 1 por vez | 2,75 s | 3,05 s | 0 |
| Vitrine inteira, 5 simultâneas | 5,87 s | 7,25 s | 0 |

**Produção, depois da correção** (mesmos 366 livros, poucas requisições com `curl`)

| Teste | Antes | Depois |
|---|---|---|
| Vitrine inteira, 1 por vez (mediana) | 2,75 s | 0,41 s |
| Vitrine inteira, 5 simultâneas (mediana) | 5,87 s | 0,52 s |

**Compra disputada** (pagamento simulado, local)

| Clientes | Exemplares | Vendidos | Saldo final | Erros |
|---|---|---|---|---|
| 200 | 100 | 100 | 0 | 1 |
| 1.000 | 300 | 300 | 0 | 19 |

Depois de o número de pedido virar sequência:

| Clientes | Exemplares | Vendidos | Saldo final | Erros |
|---|---|---|---|---|
| 1.000 | 300 de um livro | 300 | 0 | 0 |
| 1.000 | 100 de cada um de 50 livros | 1.000 (45 por segundo) | 4.000 | 0¹ |

¹ Com a API aquecida. Logo depois de iniciar, 136 das 1.000 compras falharam por esperar demais (20 s) por uma conexão com o banco.

**Muitas conexões ao mesmo tempo** (local, uma instância)

| Teste | Limite 8.192 (antes) | Limite 1.000 |
|---|---|---|
| Configuração, 10.000 conexões | sem memória, processo encerrado | continua no ar; 45% das requisições expiram |
| Sonda de saúde na porta 8080 durante o teste | falha | falha em 9 de 14 |
| Sonda de saúde na porta 8081 durante o teste | não existia | 14 de 14, até 0,03 s |
| Página do livro, 1.000 conexões (mediana, 2 rodadas) | 3,69 s e 2,43 s | 2,59 s e 1,59 s |

O k6 prende uma conexão por cliente até o fim, o que piora as expirações. Em produção, o Traefik reaproveita conexões.

## Conclusões

1. **O estoque resiste à disputa:** nunca vendeu mais nem menos do que havia.
2. **A vitrine era o gargalo.** `GET /store/products` fazia cerca de 18 comandos SQL por livro, porque buscava filial, item, imagens e saldo um a um. Corrigido com consultas em bloco (`ARCHITECTURE.md` §5.4.13).
3. **Não há cache Redis no catálogo**, e com a correção acima ele não fez falta. O Redis guarda a renovação de login, as tentativas de login e as cotações de frete.
4. **Threads virtuais funcionam**, mas só movem a fila: o limite real são as 15 conexões de banco por instância.
5. **O número de pedido repetia** por ser sorteado com 4 dígitos por dia, e a compra falhava. Corrigido com sequência por loja (`ARCHITECTURE.md` §5.4.14).
6. **100.000 requisições ao mesmo tempo** não cabem em um servidor deste porte. O teste usou 100.000 requisições no total, com 1.000 simultâneas.
