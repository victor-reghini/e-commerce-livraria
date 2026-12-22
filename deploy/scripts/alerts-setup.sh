#!/usr/bin/env bash
# ==============================================================================
# Configura (ou troca) o destino dos alertas: Telegram. Rodar NO SERVIDOR, como root.
#
#   1) Crie o bot e descubra o chat id (passo a passo em deploy/docs/ADMIN.md §12.2 e na /documentation).
#   2) Grave as duas informações em /root/.alerts-telegram.env (modo 600) — NUNCA no git, nem no chat:
#        TELEGRAM_BOT_TOKEN=123456:ABC...
#        TELEGRAM_CHAT_ID=123456789          (grupo: número negativo, ex. -1001234567890)
#   3) Rode:  /opt/ecommerce/scripts/alerts-setup.sh        (envia uma mensagem de teste)
#      Para remover o Telegram e voltar ao receptor vazio:  alerts-setup.sh off
#
# O arquivo vira o Secret "alertmanager-config" (namespace monitoring). Para um app próprio de alertas no
# futuro, basta adicionar um webhook_configs ao receptor (ver ADMIN.md §12.3).
# ==============================================================================
set -euo pipefail
export KUBECONFIG=/etc/rancher/k3s/k3s.yaml
ENVF=/root/.alerts-telegram.env

if [ "${1:-}" = off ]; then
  kubectl -n monitoring create secret generic alertmanager-config --from-literal=alertmanager.yml='route: {receiver: nenhum}
receivers: [{name: nenhum}]' --dry-run=client -o yaml | kubectl apply -f -
  kubectl -n monitoring rollout restart deployment/alertmanager
  echo "Telegram desativado."; exit 0
fi

[ -f /opt/ecommerce/host.env ] && { set -a; . /opt/ecommerce/host.env; set +a; }
: "${BASE_HOST:?BASE_HOST não definido em /opt/ecommerce/host.env}"
[ -f "$ENVF" ] || { echo "Crie $ENVF com TELEGRAM_BOT_TOKEN e TELEGRAM_CHAT_ID (veja o cabeçalho deste script)." >&2; exit 1; }
[ "$(stat -c %a "$ENVF")" = 600 ] || { chmod 600 "$ENVF"; echo "(permissão de $ENVF ajustada para 600)"; }
# shellcheck disable=SC1090
set -a; . "$ENVF"; set +a
: "${TELEGRAM_BOT_TOKEN:?falta TELEGRAM_BOT_TOKEN}"; : "${TELEGRAM_CHAT_ID:?falta TELEGRAM_CHAT_ID}"
[[ "$TELEGRAM_CHAT_ID" =~ ^-?[0-9]+$ ]] || { echo "TELEGRAM_CHAT_ID deve ser um número (ex.: 123456789 ou -100123...)." >&2; exit 1; }

echo "Validando o token no Telegram..."
curl -fsS "https://api.telegram.org/bot${TELEGRAM_BOT_TOKEN}/getMe" >/dev/null || { echo "Token inválido ou sem acesso à api.telegram.org." >&2; exit 1; }
curl -fsS "https://api.telegram.org/bot${TELEGRAM_BOT_TOKEN}/sendMessage" \
  --data-urlencode "chat_id=${TELEGRAM_CHAT_ID}" \
  --data-urlencode "text=✅ Livraria: alertas configurados. Você receberá aqui avisos de módulos fora do ar, disco cheio, certificado vencendo etc." >/dev/null \
  || { echo "Não consegui enviar ao chat ${TELEGRAM_CHAT_ID}. Você mandou /start para o bot (ou adicionou o bot ao grupo)?" >&2; exit 1; }

CFG="$(mktemp)"; trap 'rm -f "$CFG"' EXIT
cat > "$CFG" <<YML
global:
  resolve_timeout: 5m
route:
  receiver: telegram
  group_by: [alertname, svc]
  group_wait: 30s
  group_interval: 5m
  repeat_interval: 4h
  routes:
    - matchers: ['alertname = "Watchdog"']
      receiver: nenhum
inhibit_rules:
  # Se o módulo está fora do ar, não avisa também "lento"/"não pronto" sobre o mesmo módulo.
  - source_matchers: ['alertname = "ModuloForaDoAr"']
    target_matchers: ['alertname =~ "ApiLenta|PodNaoPronto"']
receivers:
  - name: nenhum
  - name: telegram
    telegram_configs:
      - bot_token: '${TELEGRAM_BOT_TOKEN}'
        chat_id: ${TELEGRAM_CHAT_ID}
        parse_mode: HTML
        send_resolved: true
        message: |-
          {{ if eq .Status "firing" }}🔴{{ else }}🟢{{ end }} <b>{{ .CommonLabels.alertname }}</b> ({{ .Status }})
          {{ range .Alerts }}• {{ .Annotations.summary }}
          {{ if .Annotations.description }}  <i>{{ .Annotations.description }}</i>
          {{ end }}{{ end }}🔗 https://painel.${BASE_HOST}  ·  https://grafana.${BASE_HOST}
YML
kubectl -n monitoring create secret generic alertmanager-config --from-file=alertmanager.yml="$CFG" --dry-run=client -o yaml | kubectl apply -f -
kubectl -n monitoring rollout restart deployment/alertmanager
kubectl -n monitoring rollout status deployment/alertmanager --timeout=120s
echo "Pronto: alertas serão enviados ao Telegram (chat ${TELEGRAM_CHAT_ID}). Mensagem de teste enviada."
