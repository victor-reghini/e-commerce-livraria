// Telas da equipe com o histórico cheio (só leitura). Uso e resultados: load-tests/README.md
import http from 'k6/http';
import { check, fail } from 'k6';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const TENANT = __ENV.TENANT_ID || '00000000-0000-0000-0000-000000000001';
const COMPANY = __ENV.COMPANY_ID || '00000000-0000-0000-0000-000000000500';
const VUS = Number(__ENV.VUS || 10);

export const options = {
  scenarios: {
    equipe: { executor: 'shared-iterations', vus: VUS, iterations: Number(__ENV.TOTAL || VUS * 10), maxDuration: '5m' },
  },
  thresholds: { http_req_failed: ['rate<0.01'], http_req_duration: [`p(95)<${__ENV.P95_MS || 2000}`] },
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
  discardResponseBodies: true,
};

export function setup() {
  if (!__ENV.EMAIL || !__ENV.SENHA) fail('informe EMAIL e SENHA de um usuário da equipe');
  const login = http.post(
    `${BASE}/api/v1/auth/login`,
    JSON.stringify({ email: __ENV.EMAIL, password: __ENV.SENHA }),
    { headers: { 'X-Tenant-ID': TENANT, 'Content-Type': 'application/json' }, responseType: 'text' }
  );
  if (login.status !== 200) fail(`login: ${login.status}`);
  return { token: login.json('accessToken') };
}

const telas = [
  ['pedidos', '/api/v1/sales-history?size=20'],
  ['fiscal', '/api/v1/fiscal/invoices/search?size=20'],
  ['sem-nota', '/api/v1/fiscal/pending-orders?size=20'],
  ['orcamentos', '/api/v1/budgets/search?size=15'],
  ['eventos', '/api/v1/fair-events'],
  ['pdv-catalogo', `/api/v1/pos/sync/catalog?companyId=${COMPANY}`],
];

export default function ({ token }) {
  const [name, path] = telas[(__VU + __ITER) % telas.length];
  const res = http.get(BASE + path, {
    headers: { 'X-Tenant-ID': TENANT, Authorization: `Bearer ${token}`, 'Accept-Encoding': 'gzip' },
    timeout: '60s',
    tags: { name },
  });
  check(res, { 'respondeu 200': (r) => r.status === 200 });
}
