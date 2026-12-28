// Muitos clientes comprando ao mesmo tempo, todos o mesmo livro ou divididos entre LIVROS títulos. CRIA produto, estoque e pedidos: só para banco descartável.
import http from 'k6/http';
import { check, fail } from 'k6';
import { Counter } from 'k6/metrics';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const TENANT = __ENV.TENANT_ID || '00000000-0000-0000-0000-000000000001';
const COMPANY = __ENV.COMPANY_ID || '00000000-0000-0000-0000-000000000500';
const CLIENTES = Number(__ENV.CLIENTES || 200);
const LIVROS = Number(__ENV.LIVROS || 1);
// Exemplares de cada livro
const ESTOQUE = Number(__ENV.ESTOQUE || Math.floor(CLIENTES / LIVROS / 2));
if (CLIENTES % LIVROS !== 0) throw new Error('CLIENTES precisa ser múltiplo de LIVROS');
const POR_LIVRO = CLIENTES / LIVROS;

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
    compras_concluidas: [`count==${LIVROS * Math.min(ESTOQUE, POR_LIVRO)}`],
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
  const linhas = Array.from({ length: LIVROS }, (_, i) => `Teste de carga ${codigo} ${i},${codigo}-${i},50.00,300,${ESTOQUE}`);
  const csv = `titulo,sku,preco,peso,estoque\n${linhas.join('\n')}\n`;
  const res = http.post(
    `${BASE}/api/v1/products/import?companyId=${COMPANY}`,
    { file: http.file(csv, 'carga.csv', 'text/csv') },
    { headers: auth }
  );
  const busca = http.get(`${BASE}/api/v1/store/search?q=${codigo}&limit=${LIVROS}`, { headers: loja });
  const produtos = busca.status === 200 ? busca.json() : [];
  if (produtos.length !== LIVROS) fail(`importação: ${res.status} ${res.body}`);
  return produtos.map((p) => ({ slug: p.slug, skuId: p.skus[0].id }));
}

export default function (livros) {
  const { skuId } = livros[__VU % LIVROS];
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

export function teardown(livros) {
  const saldos = livros.map(({ slug }) =>
    http.get(`${BASE}/api/v1/store/products/${slug}`, { headers: loja }).json('skus.0.availableStock')
  );
  console.log(`saldo final somado: ${saldos.reduce((a, b) => a + b, 0)} (começou com ${LIVROS * ESTOQUE})`);
  check(saldos, { 'saldo final certo': (s) => s.every((n) => n === Math.max(0, ESTOQUE - POR_LIVRO)) });
}
