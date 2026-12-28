#!/usr/bin/env bash
# Vigia EXTERNO da livraria (roda no SERVIDOR DE CASA, não no VPS): se o VPS inteiro cair, os alertas que moram nele
# caem junto. Testa a API e o site a cada minuto (timer systemd) e avisa no Telegram por conta própria.
#
#   vigia.sh         uma rodada de verificação (é o que o timer executa)
#   vigia.sh teste   envia uma mensagem de teste
#   vigia.sh status  mostra a situação de cada alvo
#
# Config (modo 600): ~/.config/ecommerce-vigia/env (veja env.example)
set -euo pipefail

CONF="${VIGIA_CONF:-$HOME/.config/ecommerce-vigia/env}"
STATE="${VIGIA_STATE:-$HOME/.local/state/ecommerce-vigia}"
[ -f "$CONF" ] || { echo "Falta $CONF (veja env.example)." >&2; exit 1; }
# shellcheck disable=SC1090
. "$CONF"
: "${TELEGRAM_BOT_TOKEN:?falta em $CONF}" "${TELEGRAM_CHAT_ID:?falta em $CONF}" "${ALVOS:?falta em $CONF}"
FALHAS_PARA_AVISAR="${FALHAS_PARA_AVISAR:-3}"      # rodadas seguidas (= minutos) antes de avisar
REPETIR_MIN="${REPETIR_MIN:-60}"                   # enquanto continuar fora, repete o aviso
INTERNET_TESTE="${INTERNET_TESTE:-https://www.cloudflare.com/cdn-cgi/trace https://api.github.com}"
TELEGRAM_API="${TELEGRAM_API:-https://api.telegram.org}"
mkdir -p "$STATE"
now="$(date +%s)"

# O endereço vai pela entrada padrão para o token não aparecer na lista de processos.
send() {
  printf 'url = "%s/bot%s/sendMessage"\n' "$TELEGRAM_API" "$TELEGRAM_BOT_TOKEN" |
    curl -fsS -m 10 -o /dev/null --config - --data-urlencode "chat_id=$TELEGRAM_CHAT_ID" --data-urlencode "text=$1"
}
answers() { curl -fsSL -m 8 -o /dev/null "$1" 2>/dev/null; }
internet_ok() { local u; for u in $INTERNET_TESTE; do answers "$u" && return 0; done; return 1; }
port_open() { timeout 5 bash -c "exec 3<>/dev/tcp/$1/$2" 2>/dev/null; }
duration() { local m=$(( ($1 + 59) / 60 )); if [ "$m" -ge 60 ]; then echo "$((m / 60)) h $((m % 60)) min"; else echo "$m min"; fi; }

# Diferencia "o servidor inteiro sumiu" de "o servidor está de pé, mas a aplicação não responde".
diagnosis() {
  local host="${1#*://}"; host="${host%%/*}"
  if port_open "$host" 443 || port_open "$host" 22; then
    echo "O servidor responde na rede, mas a aplicação não."
  else
    echo "O servidor inteiro não responde na rede."
  fi
}

check() {
  local name="$1" url="$2" file="$STATE/$1" fails=0 since=0 alerted=0
  # shellcheck disable=SC1090
  [ -f "$file" ] && . "$file"
  if answers "$url"; then
    # Se o Telegram falhar, o estado fica como está e o aviso sai na próxima rodada.
    if [ "$alerted" -gt 0 ]; then send "🟢 $name voltou. Ficou fora por cerca de $(duration $((now - since)))." || return 0; fi
    fails=0 since=0 alerted=0
  else
    [ "$fails" -gt 0 ] || since="$now"
    fails=$((fails + 1))
    if [ "$fails" -ge "$FALHAS_PARA_AVISAR" ] && [ $((now - alerted)) -ge $((REPETIR_MIN * 60)) ]; then
      if send "🔴 $name fora do ar há cerca de $(duration $((now - since))).
$(diagnosis "$url")
$url
(vigia externo, $(hostname))"; then alerted="$now"; fi
    fi
  fi
  printf 'fails=%s since=%s alerted=%s\n' "$fails" "$since" "$alerted" > "$file.tmp" && mv "$file.tmp" "$file"
}

each_target() {
  local line
  while IFS= read -r line; do
    [ -n "${line// /}" ] || continue
    "$1" "${line%%=*}" "${line#*=}"
  done <<< "$ALVOS"
}

# Sinal semanal: sem ele, ninguém perceberia que o próprio vigia parou.
weekly() {
  local file="$STATE/.semanal" last=0
  [ -f "$file" ] && last="$(cat "$file")"
  [ $((now - last)) -ge $((7 * 86400)) ] || return 0
  if send "✅ Vigia externo ativo em $(hostname). Esta mensagem chega uma vez por semana; se parar de chegar, verifique o servidor de casa."; then
    echo "$now" > "$file"
  fi
}

show() {
  local fails=0 since=0 alerted=0
  # shellcheck disable=SC1090
  [ -f "$STATE/$1" ] && . "$STATE/$1"
  if [ "$fails" -eq 0 ]; then echo "$1: ok"; else echo "$1: falhando há $(duration $((now - since))) ($fails rodadas)"; fi
}

case "${1:-}" in
  teste) send "🔔 Teste do vigia externo ($(hostname)). Os avisos de queda chegarão aqui."; echo "Mensagem de teste enviada." ;;
  status) each_target show ;;
  "")
    # Sem internet em casa tudo parece fora do ar: não conta como falha.
    if ! internet_ok; then echo "Sem internet neste servidor; rodada ignorada."; exit 0; fi
    each_target check
    weekly ;;
  *) echo "uso: vigia.sh [teste|status]" >&2; exit 2 ;;
esac
