// Muitos clientes comprando o mesmo livro ao mesmo tempo. CRIA produto, estoque e pedidos: só para banco descartável.
import http from 'k6/http';
import { check, fail } from 'k6';
import { Counter } from 'k6/metrics';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const TENANT = __ENV.TENANT_ID || '00000000-0000-0000-0000-000000000001';
const COMPANY = __ENV.COMPANY_ID || '00000000-0000-0000-0000-000000000500';
const CLIENTES = Number(__ENV.CLIENTES || 200);
const ESTOQUE = Number(__ENV.ESTOQUE || Math.floor(CLIENTES / 2));

if (!/^http:\/\/(localhost|127\.0\.0\.1)(:|\/|$)/.test(BASE)) {
  throw new Error('compra.js grava pedidos e só roda contra um ambiente local');
}

const vendidos = new Counter('compras_concluidas');
const semEstoque = new Counter('compras_sem_estoque');
const erros = new Counter('compras_com_erro');

export const options = {
  scenarios: {
    compra: {
      executor: 'per-vu-iterations',
      vus: CLIENTES,
      iterations: 1,
      maxDuration: '2m',
    },
  },
  thresholds: {
    compras_concluidas: [`count==${Math.min(ESTOQUE, CLIENTES)}`],
    compras_com_erro: ['count==0'],
    checks: ['rate==1'],
  },
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
};

const loja = { 'X-Tenant-ID': TENANT, 'Content-Type': 'application/json' };

export function setup() {
  const login = http.post(
    `${BASE}/api/v1/auth/login`,
    JSON.stringify({
      email: __ENV.EMAIL || 'admin@livrariamatriz.com.br',
      password: __ENV.SENHA || 'Admin@123456',
    }),
    { headers: loja }
  );
  if (login.status !== 200) fail(`login: ${login.status}`);
  const auth = { 'X-Tenant-ID': TENANT, Authorization: `Bearer ${login.json('accessToken')}` };

  const codigo = `CARGA${Date.now()}`;
  const csv = `titulo,sku,preco,peso,estoque\nTeste de carga ${codigo},${codigo},50.00,300,${ESTOQUE}\n`;
  const res = http.post(
    `${BASE}/api/v1/products/import?companyId=${COMPANY}`,
    { file: http.file(csv, 'carga.csv', 'text/csv') },
    { headers: auth }
  );
  const busca = http.get(`${BASE}/api/v1/store/search?q=${codigo}&limit=1`, { headers: loja });
  const produto = busca.status === 200 ? busca.json()[0] : null;
  if (!produto) fail(`importação: ${res.status} ${res.body}`);
  return { slug: produto.slug, skuId: produto.skus[0].id };
}

export default function ({ skuId }) {
  const sessionId = `carga-${__VU}-${Date.now()}`;
  const item = http.post(
    `${BASE}/api/v1/ecommerce/cart/items?sessionId=${sessionId}`,
    JSON.stringify({ skuId, quantity: 1 }),
    { headers: loja, tags: { name: 'carrinho' } }
  );
  if (item.status >= 400) {
    (item.status === 400 || item.status === 409 ? semEstoque : erros).add(1);
    return;
  }
  const res = http.post(
    `${BASE}/api/v1/ecommerce/checkout`,
    JSON.stringify({
      sessionId,
      customerName: 'Teste de carga',
      customerEmail: 'carga@example.com',
      customerDocument: '12345678909',
      shippingCarrier: 'CORREIOS',
      shippingService: 'PAC',
      paymentMethod: 'PIX',
      shippingAddress: {
        street: 'Rua A',
        number: '1',
        neighborhood: 'Centro',
        city: 'Santos',
        state: 'SP',
        zipCode: '11000000',
      },
    }),
    { headers: loja, tags: { name: 'checkout' }, timeout: '60s' }
  );
  if (res.status === 201) vendidos.add(1);
  else if ((res.status === 400 || res.status === 409) && /estoque|saldo/i.test(res.body)) semEstoque.add(1);
  else {
    erros.add(1);
    console.error(`checkout ${res.status} ${String(res.body).slice(0, 200)}`);
  }
}

export function teardown({ slug }) {
  const res = http.get(`${BASE}/api/v1/store/products/${slug}`, { headers: loja });
  const saldo = res.json('skus.0.availableStock');
  console.log(`saldo final: ${saldo} (começou com ${ESTOQUE})`);
  check(saldo, { 'saldo final certo': (s) => s === Math.max(0, ESTOQUE - CLIENTES) });
}
