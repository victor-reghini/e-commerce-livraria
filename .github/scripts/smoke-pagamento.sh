#!/usr/bin/env bash
# Pagamento aprovado -> RabbitMQ -> NF-e, contra app + Postgres + RabbitMQ reais (job "smoke" do CI).
# SÓ para ambiente descartável: cria produto, estoque, pedido e nota fiscal. Não rode em produção.
set -euo pipefail
BASE="http://localhost:8080"
TENANT="00000000-0000-0000-0000-000000000001"
COMPANY="00000000-0000-0000-0000-000000000500"
RUN="$(date +%s)"

TOKEN="$(curl -fsS -X POST "$BASE/api/v1/auth/login" -H 'Content-Type: application/json' -H "X-Tenant-ID: $TENANT" \
  -d '{"email":"admin@livrariamatriz.com.br","password":"Admin@123456"}' | jq -r .accessToken)"
H=(-H "Authorization: Bearer $TOKEN" -H "X-Tenant-ID: $TENANT" -H 'Content-Type: application/json')

SKU="$(curl -fsS -X POST "$BASE/api/v1/products" "${H[@]}" -d "{\"tenantId\":\"$TENANT\",\"title\":\"Smoke $RUN\",\"slug\":\"smoke-$RUN\",\"productType\":\"BOOK\",
  \"initialSkus\":[{\"tenantId\":\"$TENANT\",\"skuCode\":\"SMK$RUN\",\"weightGrams\":300,\"price\":39.9,\"promotionalPrice\":29.9,\"costPrice\":20,\"ncm\":\"49019900\",\"cfop\":\"5102\"}]}" | jq -r '.skus[0].id')"
psql "${SMOKE_DATABASE_URL:?defina SMOKE_DATABASE_URL}" -qc \
  "INSERT INTO stock_items (tenant_id, company_id, sku_id, quantity) VALUES ('$TENANT', '$COMPANY', '$SKU', 10)"

curl -fsS -o /dev/null -X POST "$BASE/api/v1/ecommerce/cart/items?sessionId=smoke-$RUN" "${H[@]}" -d "{\"skuId\":\"$SKU\",\"quantity\":1}"
new_order() { curl -fsS -X POST "$BASE/api/v1/ecommerce/checkout" "${H[@]}" -d "{\"sessionId\":\"$1\",\"customerName\":\"Smoke\",
  \"customerEmail\":\"smoke@example.com\",\"customerDocument\":\"12345678909\",\"shippingCarrier\":\"CORREIOS\",\"shippingService\":\"PAC\",
  \"paymentMethod\":\"$2\",\"expectedTotal\":${3:-null},\"cardToken\":\"tok_visa_smoke\",
  \"shippingAddress\":{\"street\":\"Rua A\",\"number\":\"1\",\"neighborhood\":\"Centro\",\"city\":\"Santos\",\"state\":\"SP\",\"zipCode\":\"11000000\"}}" | jq -r .id; }
ORDER="$(new_order "smoke-$RUN" CREDIT_CARD)"

# Atualizar o pedido não pode apagar itens e pagamentos (antes o PIX confirmado ficava sem itens e a NF-e saía vazia)
curl -fsS -o /dev/null -X POST "$BASE/api/v1/ecommerce/cart/items?sessionId=smoke-pix-$RUN" "${H[@]}" -d "{\"skuId\":\"$SKU\",\"quantity\":1}"
# Total diferente do que o cliente viu é recusado, sem criar pedido (o curl -f falha com o 400)
if new_order "smoke-pix-$RUN" PIX 1 >/dev/null 2>&1; then echo "  FALHA compra com total divergente foi aceita"; exit 1; else echo "  ok   total diferente do mostrado é recusado"; fi
# Produto desativado: quem já o tinha no carrinho não finaliza, e ninguém mais adiciona
PRODUCT="$(psql "$SMOKE_DATABASE_URL" -Atc "SELECT product_id FROM skus WHERE id='$SKU'")"
activate() { curl -fsS -o /dev/null -X PATCH "$BASE/api/v1/products/$PRODUCT/status?active=$1" "${H[@]}"; }
activate false
if new_order "smoke-pix-$RUN" PIX >/dev/null 2>&1; then echo "  FALHA produto desativado foi vendido"; exit 1; else echo "  ok   produto desativado não é vendido"; fi
ADD="$(curl -s -o /dev/null -w '%{http_code}' -X POST "$BASE/api/v1/ecommerce/cart/items?sessionId=smoke-ina-$RUN" "${H[@]}" -d "{\"skuId\":\"$SKU\",\"quantity\":1}")"
if [ "$ADD" = 400 ]; then echo "  ok   produto desativado não entra no carrinho"; else echo "  FALHA adicionar produto desativado respondeu $ADD"; exit 1; fi
activate true
PIX="$(new_order "smoke-pix-$RUN" PIX)"
PRICE="$(curl -fsS "$BASE/api/v1/ecommerce/orders/$PIX" "${H[@]}" | jq -r '.items[0].unitPrice')"
if [ "$(jq -n "$PRICE == 29.9")" = true ]; then echo "  ok   checkout cobra o preço promocional"; else echo "  FALHA checkout cobrou $PRICE em vez de 29.9"; exit 1; fi
curl -fsS -o /dev/null -X POST "$BASE/api/v1/ecommerce/orders/$PIX/confirm-payment" "${H[@]}" -d '{}'
KEPT="$(curl -fsS "$BASE/api/v1/ecommerce/orders/$PIX" "${H[@]}" | jq -r '"\(.status) \(.items|length) \(.payments|length)"')"
if [ "$KEPT" = "PAGO 1 1" ]; then echo "  ok   pedido confirmado mantém itens e pagamentos"; else echo "  FALHA pedido confirmado: esperado 'PAGO 1 1', obtido '$KEPT'"; exit 1; fi

for _ in $(seq 1 30); do
  STATUS="$(curl -fsS "$BASE/api/v1/fiscal/invoices" "${H[@]}" | jq -r --arg o "$ORDER" '[.[] | select(.orderId==$o) | .status] | join(",")')"
  if [ "$STATUS" = AUTORIZADA ]; then echo "  ok   pedido pago gerou NF-e pela fila"; exit 0; fi
  sleep 1
done
echo "  FALHA pedido $ORDER pago sem NF-e após 30s (status: '${STATUS:-nenhuma}')"; exit 1
