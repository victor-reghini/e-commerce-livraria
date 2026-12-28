// Navegação na loja (só leitura). Uso e resultados: load-tests/README.md
import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const TENANT = __ENV.TENANT_ID || '00000000-0000-0000-0000-000000000001';
const ROTA = __ENV.ROTA || 'navegacao';
const VUS = Number(__ENV.VUS || 50);

// TAXA: requisições por segundo durante DURACAO. Sem ela, TOTAL requisições divididas entre VUS conexões simultâneas.
const carga = __ENV.TAXA
  ? {
      executor: 'constant-arrival-rate',
      rate: Number(__ENV.TAXA),
      timeUnit: '1s',
      duration: __ENV.DURACAO || '30s',
      preAllocatedVUs: VUS,
      maxVUs: Number(__ENV.MAX_VUS || VUS * 4),
    }
  : {
      executor: 'shared-iterations',
      vus: VUS,
      iterations: Number(__ENV.TOTAL || VUS * 20),
      maxDuration: __ENV.DURACAO || '5m',
    };

export const options = {
  scenarios: { loja: carga },
  thresholds: {
    http_req_failed: ['rate<0.01'],
    http_req_duration: [`p(95)<${__ENV.P95_MS || 1000}`],
  },
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
  discardResponseBodies: true,
};

const params = {
  headers: { 'X-Tenant-ID': TENANT, 'Accept-Encoding': 'gzip' },
  timeout: __ENV.TIMEOUT || '30s',
};
const status = new Counter('respostas_por_status');

export function setup() {
  const res = http.get(`${BASE}/api/v1/store/products?page=0&size=50`, { ...params, responseType: 'text' });
  if (res.status !== 200) throw new Error(`A loja respondeu ${res.status} em ${BASE}`);
  const slugs = res.json().map((p) => p.slug);
  if (!slugs.length) throw new Error('A loja não tem produto ativo para o teste');
  return { slugs };
}

const pick = (list) => list[Math.floor(Math.random() * list.length)];

const rotas = {
  // A página inicial inteira, como o navegador a pede
  vitrine: () => ['vitrine', '/api/v1/store/products?page=0&size=500'],
  pagina: () => ['pagina', '/api/v1/store/products?page=0&size=24'],
  produto: ({ slugs }) => ['produto', `/api/v1/store/products/${pick(slugs)}`],
  busca: () => ['busca', `/api/v1/store/search?q=${pick(['livro', 'historia', 'arte', 'educacao', 'a'])}&limit=6`],
  config: () => ['config', '/api/v1/store/config'],
};

function navegacao(data) {
  const r = Math.random();
  if (r < 0.1) return rotas.vitrine();
  if (r < 0.6) return rotas.produto(data);
  if (r < 0.8) return rotas.busca();
  return rotas.config();
}

export default function (data) {
  const [name, path] = (rotas[ROTA] || navegacao)(data);
  const res = http.get(BASE + path, { ...params, tags: { name } });
  status.add(1, { status: String(res.status) });
  check(res, { 'respondeu 200': (r) => r.status === 200 });
}
