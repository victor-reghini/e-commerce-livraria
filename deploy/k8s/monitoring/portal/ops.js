// Ações do painel sobre o Deployment "backend" (nginx + njs). O corpo do PATCH é montado aqui: quem chama não escolhe
// o que muda. No cluster, a policy "portal-so-reinicia" (portal.yaml) recusa qualquer outra alteração.
import fs from 'fs';

const TOKEN = '/var/run/secrets/kubernetes.io/serviceaccount/token';
const RESTARTED_AT = 'kubectl.kubernetes.io/restartedAt';

// O token do ServiceAccount é renovado pelo Kubernetes: lido a cada pedido.
function auth() {
  return 'Bearer ' + fs.readFileSync(TOKEN, 'utf8').trim();
}

function reply(r, status, body) {
  r.headersOut['Content-Type'] = 'application/json; charset=utf-8';
  r.headersOut['Cache-Control'] = 'no-store';
  r.return(status, JSON.stringify(body));
}

function summary(d) {
  const s = d.status || {}, notes = d.metadata.annotations || {}, wanted = d.spec.replicas;
  const image = d.spec.template.spec.containers[0].image;
  return {
    commit: notes['livraria/commit'] || null,
    deployedAt: notes['livraria/deployed-at'] || null,
    digest: image.indexOf('@') > 0 ? image.split('@')[1] : null,
    restartedAt: (d.spec.template.metadata.annotations || {})[RESTARTED_AT] || null,
    replicas: wanted,
    ready: s.readyReplicas || 0,
    // Troca em andamento: ainda há pod da versão anterior ou pod novo que não ficou pronto.
    rolling: (s.observedGeneration || 0) < d.metadata.generation || (s.updatedReplicas || 0) < wanted
      || (s.replicas || 0) > (s.updatedReplicas || 0) || (s.availableReplicas || 0) < wanted
  };
}

async function read(r) {
  const res = await r.subrequest('/_k8s/backend', { method: 'GET' });
  if (res.status !== 200) {
    r.error('painel: leitura do backend respondeu ' + res.status);
    return null;
  }
  return summary(JSON.parse(res.responseText));
}

async function status(r) {
  if (r.method !== 'GET') return reply(r, 405, { error: 'Use GET.' });
  const now = await read(r);
  if (!now) return reply(r, 502, { error: 'A API do Kubernetes não respondeu.' });
  reply(r, 200, now);
}

async function restart(r) {
  if (r.method !== 'POST') return reply(r, 405, { error: 'Use POST.' });
  // O navegador reenvia o BasicAuth sozinho, até em pedidos vindos de outro site. Um cabeçalho próprio só pode ser
  // enviado pela página do painel.
  const site = r.headersIn['Sec-Fetch-Site'];
  if (r.headersIn['X-Painel-Acao'] !== 'reiniciar-backend' || (site && site !== 'same-origin')) {
    return reply(r, 403, { error: 'Pedido recusado: use o botão do painel.' });
  }
  const now = await read(r);
  if (!now) return reply(r, 502, { error: 'A API do Kubernetes não respondeu.' });
  if (now.rolling) return reply(r, 409, { error: 'Já há uma troca de instâncias em andamento. Aguarde terminar.' });

  const notes = {};
  notes[RESTARTED_AT] = new Date().toISOString().replace(/\.\d+Z$/, 'Z');
  const res = await r.subrequest('/_k8s/backend', {
    method: 'PATCH', body: JSON.stringify({ spec: { template: { metadata: { annotations: notes } } } })
  });
  if (res.status !== 200) {
    r.error('painel: reinício do backend respondeu ' + res.status + ' ' + res.responseText.slice(0, 300));
    return reply(r, 502, { error: 'O Kubernetes recusou o reinício (' + res.status + ').' });
  }
  r.warn('painel: reinício do backend pedido por ' + (r.headersIn['X-Forwarded-For'] || r.remoteAddress));
  reply(r, 202, { restartedAt: notes[RESTARTED_AT] });
}

export default { auth, status, restart };
