#!/usr/bin/env bash
# Testa vigia.sh contra um servidor falso (site, internet e Telegram). Não envia nada de verdade. Roda no CI.
set -euo pipefail
cd "$(dirname "$0")"
T="$(mktemp -d)"; export T
python3 - <<'PY' &
import http.server, os, urllib.parse
T = os.environ["T"]
class H(http.server.BaseHTTPRequestHandler):
    def reply(self, name):
        self.send_response(503 if os.path.exists(f"{T}/{name}.fora") else 200); self.end_headers()
    def do_GET(self): self.reply(self.path.strip("/"))
    def do_POST(self):
        body = urllib.parse.parse_qs(self.rfile.read(int(self.headers["Content-Length"])).decode())
        if self.path == "/botSEGREDO/sendMessage" and not os.path.exists(f"{T}/telegram.fora"):
            open(f"{T}/msgs", "a").write(body["text"][0].replace("\n", " ") + "\n")
        self.reply("telegram")
    def log_message(self, *a): pass
s = http.server.ThreadingHTTPServer(("127.0.0.1", 0), H)
open(f"{T}/porta.tmp", "w").write(str(s.server_port)); os.rename(f"{T}/porta.tmp", f"{T}/porta")
s.serve_forever()
PY
PID=$!; trap 'kill $PID; rm -rf "$T"' EXIT
for _ in $(seq 50); do [ -f "$T/porta" ] && break; sleep 0.1; done
B="http://127.0.0.1:$(cat "$T/porta")"
cat > "$T/env" <<CFG
TELEGRAM_BOT_TOKEN=SEGREDO
TELEGRAM_CHAT_ID=1
TELEGRAM_API=$B
INTERNET_TESTE=$B/internet
ALVOS="
API=$B/api
Loja=$B/loja
"
CFG
export VIGIA_CONF="$T/env" VIGIA_STATE="$T/estado"
mkdir -p "$T/estado"; date +%s > "$T/estado/.semanal"; touch "$T/msgs"
run() { local _; for _ in $(seq "$1"); do ./vigia.sh > /dev/null; done; }
expect() { # descrição, total de mensagens, trecho esperado na última
  local n last; n="$(wc -l < "$T/msgs")"; last="$(tail -1 "$T/msgs")"
  if [ "$n" -eq "$2" ] && [[ "$last" == *"${3:-}"* ]]; then echo "  ok   $1"; else echo "  FALHA $1: $n mensagem(ns), última: $last"; exit 1; fi
}
run 3;                           expect "tudo no ar: silêncio" 0
touch "$T/api.fora"; run 2;      expect "oscilação de 2 rodadas não avisa" 0
run 1;                           expect "3ª falha seguida avisa, só do alvo que caiu" 1 "🔴 API fora do ar"
run 3;                           expect "não repete a cada minuto" 1
[ "$(./vigia.sh status | grep -c ': ok')" = 1 ] && echo "  ok   status mostra quem está falhando"
sed -i "s/alerted=[0-9]*/alerted=$(($(date +%s) - 3700))/" "$T/estado/API"
run 1;                           expect "repete depois de 1 h" 2 "🔴 API"
touch "$T/telegram.fora"; rm "$T/api.fora"; run 1; expect "Telegram fora: não perde o aviso" 2
rm "$T/telegram.fora"; run 1;    expect "volta é avisada quando o Telegram responde" 3 "🟢 API voltou"
touch "$T/internet.fora" "$T/api.fora" "$T/loja.fora"; run 5; expect "sem internet em casa: não acusa o VPS" 3
rm "$T"/*.fora; echo 0 > "$T/estado/.semanal"; run 2; expect "sinal semanal sai uma vez" 4 "Vigia externo ativo"
