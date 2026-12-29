# Nota fiscal de verdade: provedor, certificado e o que falta

Hoje a emissão é **simulada**: as notas do sistema não têm valor fiscal. Este estudo compara os provedores, lista as
perguntas para o contador e o que precisa mudar no código. Preços lidos em **28/12/2026**; confirme antes de contratar.

## 1. Recomendação

**Focus NFe, plano Retail (R$ 62,90/mês)**, com comunicação por provedor e não direta com a SEFAZ. Motivos:

- Emite os dois modelos que a livraria usa: NF-e (pedido do site) e NFC-e (balcão e eventos).
- Recusa a segunda emissão da mesma venda: cada nota leva uma referência nossa, e repetir a referência não gera outra nota.
- Passa a NFC-e para contingência quando a SEFAZ cai, e tem um programa local para quando a internet da loja cai.
- Teste de 30 dias, sem taxa de adesão e sem fidelidade.

**Segunda opção: Brasil NFe (R$ 49,90/mês, sem limite de notas).** É a mais barata e também funciona com a loja sem internet.
Fica atrás porque a documentação da emissão pela internet não promete recusar envio repetido, o que pode gerar duas notas
para a mesma venda.

## 2. Comparação

| | Focus NFe (Retail) | Brasil NFe | NFE.io | Webmania | Direto na SEFAZ |
|---|---|---|---|---|---|
| Mensalidade | R$ 62,90 | R$ 49,90 | R$ 190 (NF-e) + R$ 220 (NFC-e) | R$ 249,90 | R$ 0 |
| Notas incluídas | 100 NF-e e 500 NFC-e | sem limite | 250 NF-e e 2.000 NFC-e | 500 no total | sem limite |
| Nota excedente | R$ 0,16 (NF-e), R$ 0,055 (NFC-e) | não há | não publicada | R$ 0,99 | não há |
| CNPJs | 1 | 1 | sem limite¹ | 1 | sem limite |
| Fidelidade | não | não | não informada | plano anual | não há |
| SEFAZ fora do ar (NFC-e) | automática, se habilitada | automática | não encontrada | automática | por nossa conta |
| Loja sem internet | programa local, preço sob consulta | programa local incluído, versão 0.1.0 | não encontrada | não encontrada | por nossa conta |
| Evita nota repetida | sim, pela referência | não documentado | não verificado | não documentado | por nossa conta |
| Aviso automático (webhook) | sim, quando autoriza | só para lotes | sim | sim | não há |

¹ A página de preços diz "CNPJ ilimitado" nos planos anuais.

**Custo mensal estimado, um CNPJ:**

| Notas no mês | Focus NFe | Brasil NFe | NFE.io | Webmania |
|---|---|---|---|---|
| 100 NF-e + 300 NFC-e | R$ 62,90 | R$ 49,90 | R$ 410,00 | R$ 249,90 |
| 200 NF-e + 1.000 NFC-e | R$ 106,40 | R$ 49,90 | R$ 410,00 | a partir de R$ 599,90 |
| 300 NF-e + 2.000 NFC-e (mês de evento) | R$ 177,40 | R$ 49,90 | R$ 485,00 | a partir de R$ 734,90 |

- **Imposto em 2027:** a Focus passará a cobrar CBS, IBS e ISS por fora. A simulação dela leva R$ 100 para R$ 106,38.
- **Fora da lista:** a Nuvem Fiscal, porque concorrentes dizem que ela encerrou o serviço em 31/07/2026 e o site não responde
  (não consegui confirmar em fonte oficial). O PlugNotas não publica preço.
- **Direto na SEFAZ:** é possível, com bibliotecas Java livres e ativas. O custo vira manutenção: só em dezembro de 2026 as
  regras da NF-e tiveram duas versões novas (1.60 e 1.61). Vale reavaliar se o volume crescer muito.

### Perguntar à Focus antes de contratar
1. Qual o preço do Comunicador Offline (programa local)? Funciona em São Paulo e em quais sistemas?
2. Nota rejeitada, cancelada ou emitida em teste conta na franquia?
3. A NFC-e do Simples Nacional já aceita os campos novos de IBS e CBS (NT 2026.005)?
4. Por quanto tempo os XMLs ficam guardados?

## 3. Prazos que afetam a livraria

- **NFC-e em São Paulo:** obrigatória para o varejo desde 01/01/2026; o SAT não é mais aceito.
- **IBS e CBS no Simples Nacional:** os campos já existem na nota, e a obrigação começa em **01/03/2027**, segundo dois sites
  especializados. Confirme com o contador.
- **cBenef em São Paulo:** exigido também do Simples desde abril de 2026 em operações com benefício fiscal. Falta saber se
  vale para livro, que é imune.

## 4. O que só o dono pode fazer

1. **Certificado digital A1** (e-CNPJ, arquivo) do CNPJ da livraria. Vale 1 ano e custa em torno de R$ 150 a R$ 300. O A3
   (cartão ou token) não serve. A Focus pede o certificado até para testar.
2. **Credenciamento na SEFAZ-SP** para NF-e e NFC-e, com o certificado.
3. **CSC da NFC-e** (código de segurança e o número dele), gerado no portal da SEFAZ-SP: um de teste e um de produção.
4. **Conta no provedor**, no nome da livraria.

O certificado, a senha e o CSC **nunca** entram no git, no chat nem no quadro de atividades. O certificado é enviado direto no
painel do provedor.

## 5. Perguntas para o contador

**Cadastro**
1. A livraria está no Simples Nacional? Vai continuar no regime único em 2027 ou optar pelo regime regular de IBS e CBS?
2. Quais séries usar na NF-e e na NFC-e, e a partir de qual número?

**Venda de livro**
3. Para livro impresso, usamos NCM 4901.99.00 e CSOSN 300 (imune)? Quais códigos de PIS e COFINS?
4. São Paulo exige cBenef na venda de livro imune? Qual código?
5. Quais códigos de IBS e CBS usar para livro a partir de março de 2027? Encontramos CST 410 e cClassTrib 410008.
6. Qual CFOP usar na venda para outro estado, para consumidor final (6102 ou 6108)?
7. Kit de livros sai na nota como um item só ou com cada livro separado?
8. O frete cobrado do cliente entra na nota? Tem tributação própria?
9. Produtos que não são livro (papelaria, camiseta, caneca): quais NCM e tributação?

**Outros casos**
10. E-book: emitimos NF-e, nota de serviço ou outro documento? Com quais códigos?
11. Doação: qual CFOP, qual valor e qual tributação?
12. Venda a prazo (carteira do cliente): a nota sai na venda ou no recebimento? Qual forma de pagamento informar?
13. Consignação: quais notas na remessa, na venda e na devolução?
14. Troca e devolução: quem emite a nota quando o cliente é pessoa física? E depois do prazo de cancelamento?

**Eventos e feiras**
15. Qual nota acompanha os livros até o evento e qual registra o retorno (5904/1904 ou 5914/1914)?
16. No evento podemos emitir NFC-e com o CNPJ da matriz? Qual CFOP? Muda se for em outra cidade ou estado?

**Rotina**
17. Como o escritório quer receber os XMLs do mês?
18. O que fazer com os pedidos antigos que ficaram sem nota?

## 6. O que muda no sistema

A troca fica atrás da interface `SefazGatewayPort`, então o resto do sistema não precisa conhecer o provedor. Pontos do código
atual que precisam mudar antes da primeira nota real:

| Hoje | Precisa ser |
|---|---|
| Autorização, protocolo e assinatura inventados | resposta real do provedor, primeiro no ambiente de teste |
| Venda do balcão já nasce com chave inventada e situação "emitida" | nasce pendente e só vira "emitida" com a autorização |
| Falha de comunicação marca a nota como contingência | NF-e fica pendente e tenta de novo; contingência só quando o provedor confirmar |
| CSOSN 400 em todos os itens | o código que o contador definir (provável 300) |
| Sem IBS/CBS, sem QR Code da NFC-e, sem nota de devolução | incluir os três |

**Já corrigido (29/12/2026)**, com a nota ainda simulada:

- **Cidade do cliente e da filial:** código do IBGE pelo nome e estado (`Municipality`, tabela em `src/main/resources/fiscal/`).
  Compra, doação e orçamento recusam cidade que não existe no estado. Pedido antigo com cidade errada não ganha nota: a mensagem
  mostra a cidade.
- **Outro estado:** operação interestadual, com CFOP 6108 no lugar do 5102 e 6107 no lugar do 5101. Falta o contador confirmar
  (pergunta 6).
- **Pagamento:** as formas realmente usadas, sem o troco. Venda a prazo sai como boleto a prazo.
- **Código de barras e NCM:** ISBN-13 ou código do cadastro, só quando é válido; kit sai "SEM GTIN". O NCM vem do produto.
- **Evento sem CNPJ:** a nota sai com o CNPJ e a numeração da matriz, e aparece na lista dela. Falta o contador confirmar (pergunta 16).
- **Totais:** frete e desconto do pedido são divididos entre os itens, porque a SEFAZ confere a soma.

**Ordem sugerida:** ambiente de teste com NF-e, depois NFC-e, depois contingência e loja sem internet, e só então produção.
Antes de ligar, apagar as notas simuladas e decidir o que fazer com os pedidos antigos sem nota.

## 7. Fontes

- Focus NFe: [preços](https://focusnfe.com.br/precos/), [preços em 2027](https://focusnfe.com.br/precos/precos-2027-reforma-tributaria/),
  [emissão](https://doc.focusnfe.com.br/reference/emitir_nfce.md),
  [contingência](https://doc.focusnfe.com.br/docs/nfce-mecanismo-de-contingencia-offline.md),
  [programa local](https://doc.focusnfe.com.br/reference/comunicador.md)
- Brasil NFe: [preços](https://www.brasilnfe.com.br/), [emissão](https://www.brasilnfe.com.br/api/nf-e-e-nfc-e),
  [programa local](https://www.brasilnfe.com.br/agente/), [termos](https://www.brasilnfe.com.br/legal/termos)
- NFE.io: [NF-e](https://nfe.io/precos/emissao-nfe/), [NFC-e](https://nfe.io/precos/emissao-nfce/)
- Webmania: [planos](https://webmania.com.br/planos/), [API](https://webmania.com.br/en/docs/rest-api-nfe/)
- Nuvem Fiscal (relato de concorrente): [SendNF](https://sendnf.com/alternativas/nuvem-fiscal/)
- Bibliotecas Java: [Java_NFe](https://github.com/Samuel-Oliveira/Java_NFe), [nfe](https://github.com/wmixvideo/nfe)
- NFC-e em São Paulo: [CRCSP](https://online.crcsp.org.br/portal/noticias/noticia.asp?c=10087),
  [SEFAZ-SP](https://portal.fazenda.sp.gov.br/servicos/nfce)
- Simples Nacional, IBS e CBS: [Migrate](https://migrate.info/blog/brasil/nt-2026-005-nfe-simples-nacional-ibs-cbs),
  [Gerador DANFE](https://www.geradordanfe.com.br/artigos/simples-nacional-nfe-nt-2026-005)
- cBenef: [Contábeis](https://www.contabeis.com.br/noticias/76260/sefaz-sp-exige-cbenef-em-notas-fiscais-para-empresas-do-simples-nacional/)
- Códigos do livro: [CSOSN 300](https://nfe.io/blog/nota-fiscal/csosn-300/), [cClassTrib](https://www.brasilnfe.com.br/reforma-tributaria/cclasstrib/)
