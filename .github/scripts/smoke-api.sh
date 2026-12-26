#!/usr/bin/env bash
# Testes de fumaça da API contra o app real + Postgres real (rodado no job "smoke" do CI).
# Cobre regressões que os testes unitários não pegam (FK/transação, RLS, segurança):
#   - criar usuário já com filiais (antes: 500 por violação de user_companies_user_id_fkey)
#   - erros do cliente respondem 4xx (antes: 500)
#   - cliente (CUSTOMER) não consegue operações da equipe
#   - login de uma loja não acessa outra; preço de custo e e-book não são públicos
#   - limitador de tentativas de login (429)
set -euo pipefail
BASE="${BASE_URL:-http://localhost:8080}"
TENANT="${TENANT_ID:-00000000-0000-0000-0000-000000000001}"
COMPANY="${COMPANY_ID:-00000000-0000-0000-0000-000000000500}"
RUN="$(date +%s)"
fail=0

code() { curl -s -o /dev/null -w '%{http_code}' "$@"; }
expect() { # <descrição> <esperado> <obtido>
  if [ "$2" = "$3" ]; then echo "  ok   $1 ($3)"; else echo "  FALHA $1: esperado $2, obtido $3"; fail=1; fi
}
login() { curl -s -X POST "$BASE/api/v1/auth/login" -H 'Content-Type: application/json' -H "X-Tenant-ID: $TENANT" \
  -d "{\"email\":\"$1\",\"password\":\"$2\"}" | jq -r '.accessToken // empty'; }

echo "== login do administrador do seed"
# Em CI usa o admin do seed; em outro ambiente informe ADMIN_EMAIL / ADMIN_PASSWORD (e TENANT_ID, COMPANY_ID se diferirem).
TOKEN="$(login "${ADMIN_EMAIL:-admin@livrariamatriz.com.br}" "${ADMIN_PASSWORD:-Admin@123456}")"
[ -n "$TOKEN" ] || { echo "FALHA: login do admin do seed não retornou token"; exit 1; }
H=(-H "Authorization: Bearer $TOKEN" -H "X-Tenant-ID: $TENANT" -H 'Content-Type: application/json')

echo "== usuários e filiais"
# (corpo em variável: o bash 3.2 do macOS perde aspas escapadas dentro de "$(...)" e enviaria corpo vazio)
BODY_A="{\"name\":\"Smoke A\",\"email\":\"smoke-a-$RUN@example.com\",\"password\":\"Senha@12345\",\"role\":\"TENANT_ADMIN\",\"companyIds\":[\"$COMPANY\"]}"
expect "criar usuário COM filial" 201 "$(code -X POST "$BASE/api/v1/users" "${H[@]}" -d "$BODY_A")"
curl -s -X POST "$BASE/api/v1/users" "${H[@]}" \
  -d "{\"name\":\"Smoke B\",\"email\":\"smoke-b-$RUN@example.com\",\"password\":\"Senha@12345\",\"role\":\"CUSTOMER\"}" >/dev/null
USER_B="$(curl -s "$BASE/api/v1/users" "${H[@]}" | jq -r ".[] | select(.email==\"smoke-b-$RUN@example.com\") | .id")"
[ -n "$USER_B" ] || { echo "FALHA: usuário B não encontrado"; exit 1; }
expect "vincular filiais a usuário existente" 204 "$(code -X POST "$BASE/api/v1/users/$USER_B/companies" "${H[@]}" -d "[\"$COMPANY\"]")"

echo "== erros do cliente respondem 4xx"
expect "estoque sem companyId" 400 "$(code "$BASE/api/v1/stock/available" "${H[@]}")"
expect "companyId inválido"    400 "$(code "$BASE/api/v1/stock/available?companyId=abc" "${H[@]}")"
expect "método não permitido"  405 "$(code -X PUT "$BASE/api/v1/users/$USER_B/companies" "${H[@]}")"
expect "JSON inválido"         400 "$(code -X POST "$BASE/api/v1/users" "${H[@]}" -d '{nao-json')"

echo "== cliente (CUSTOMER)"
CTOKEN="$(login "smoke-b-$RUN@example.com" 'Senha@12345')"
[ -n "$CTOKEN" ] || { echo "FALHA: login do cliente"; exit 1; }
CH=(-H "Authorization: Bearer $CTOKEN" -H "X-Tenant-ID: $TENANT" -H 'Content-Type: application/json')
expect "cliente lista os próprios pedidos" 200 "$(code "$BASE/api/v1/ecommerce/orders" "${CH[@]}")"
expect "cliente NÃO despacha pedido"       403 "$(code -X POST "$BASE/api/v1/ecommerce/orders/$TENANT/ship" "${CH[@]}" -d '{"trackingCode":"x","trackingUrl":"y"}')"
expect "cliente NÃO cria usuário"          403 "$(code -X POST "$BASE/api/v1/users" "${CH[@]}" -d '{"name":"x","email":"x@example.com","password":"Senha@12345","role":"CUSTOMER"}')"
expect "sem token em rota protegida"       403 "$(code "$BASE/api/v1/users" -H "X-Tenant-ID: $TENANT")"
expect "cliente NÃO lista lojas (tenants)"   403 "$(code "$BASE/api/v1/tenants" "${CH[@]}")"
expect "cliente NÃO lê configurações da loja" 403 "$(code "$BASE/api/v1/tenants/$TENANT" "${CH[@]}")"

echo "== carrinho: o dono é o usuário do login"
cart() { curl -s "$BASE/api/v1/ecommerce/cart?sessionId=smoke-cart-$RUN-$1&customerId=$2" "${@:3}" | jq -r '.customerId'; }
expect "visitante não assume o carrinho de um cliente" null "$(cart a "$USER_B" -H "X-Tenant-ID: $TENANT")"
expect "cliente logado usa o próprio carrinho" "$USER_B" "$(cart b 11111111-1111-4111-8111-111111111111 "${CH[@]}")"
expect "login vencido no carrinho" 401 "$(code "$BASE/api/v1/ecommerce/cart?sessionId=smoke-cart-$RUN-c" -H "X-Tenant-ID: $TENANT" -H 'Authorization: Bearer vencido')"

echo "== permissões do cliente e dados internos"
for path in budgets fiscal/invoices companies observability/summary audit/logs; do
  expect "cliente NÃO lê /$path" 403 "$(code "$BASE/api/v1/$path" "${CH[@]}")"
done
expect "métricas do negócio exigem login" 403 "$(code "$BASE/api/v1/observability/summary" -H "X-Tenant-ID: $TENANT")"
for path in store/products products; do
  expect "preço de custo não é público em /$path" 0 "$(curl -s "$BASE/api/v1/$path" -H "X-Tenant-ID: $TENANT" | jq '[.. | .costPrice? // empty] | length')"
done
expect "e-book exige login" 403 "$(code "$BASE/api/v1/products/skus/$TENANT/download-ebook-url" -H "X-Tenant-ID: $TENANT")"
expect "e-book exige compra" 403 "$(code "$BASE/api/v1/products/skus/$TENANT/download-ebook-url" "${CH[@]}")"

echo "== isolamento entre lojas"
OTHER=99999999-9999-4999-8999-999999999999
for path in users ecommerce/orders budgets; do
  expect "login não vale em outra loja (/$path)" 403 "$(code "$BASE/api/v1/$path" -H "Authorization: Bearer $TOKEN" -H "X-Tenant-ID: $OTHER")"
done
expect "chamada pública sem loja" 400 "$(code "$BASE/api/v1/ecommerce/cart?sessionId=smoke-cart-$RUN-d")"
BODY_S="{\"name\":\"Smoke S\",\"email\":\"smoke-s-$RUN@example.com\",\"password\":\"Senha@12345\",\"role\":\"SUPER_ADMIN\"}"
expect "admin da loja NÃO cria SUPER_ADMIN" 403 "$(code -X POST "$BASE/api/v1/users" "${H[@]}" -d "$BODY_S")"

echo "== webhook de pagamento"
expect "webhook sem credencial é recusado" 401 "$(code -X POST "$BASE/api/v1/webhooks/pagarme" -H 'Content-Type: application/json' \
  -H "X-Tenant-ID: $TENANT" -d '{"id":"hook_smoke","type":"order.paid","data":{"id":"inexistente","status":"paid"}}')"

echo "== limitador de tentativas de login"
last=""
for i in 1 2 3 4 5 6; do
  last="$(code -X POST "$BASE/api/v1/auth/login" -H 'Content-Type: application/json' -H "X-Tenant-ID: $TENANT" \
    -d "{\"email\":\"smoke-a-$RUN@example.com\",\"password\":\"errada\"}")"
done
expect "6ª tentativa errada é bloqueada" 429 "$last"

[ "$fail" = 0 ] && echo "Smoke da API: OK" || { echo "Smoke da API: FALHOU"; exit 1; }
