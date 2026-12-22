#!/usr/bin/env bash
# ==============================================================================
# Cópia OFFSITE do backup (rodar no SERVIDOR DE CASA, não no VPS).
# O servidor de casa PUXA o backup do VPS (o VPS não alcança a rede de casa por NAT).
#   - usa uma chave SSH exclusiva, limitada no VPS ao comando de leitura backup-serve.sh
#   - confere o SHA256 de cada arquivo e o cabeçalho do pg_dump antes de aceitar
#   - mantém RETENTION_DAYS dias e avisa (arquivo de status) se algo falhar
# Config: ~/.config/ecommerce-offsite/env  (VPS_HOST, DEST_DIR, RETENTION_DAYS, KEY)
# ==============================================================================
set -euo pipefail
CONF="${OFFSITE_CONF:-$HOME/.config/ecommerce-offsite/env}"
# shellcheck disable=SC1090
[ -f "$CONF" ] && . "$CONF"
VPS_HOST="${VPS_HOST:?defina VPS_HOST em $CONF}"
DEST_DIR="${DEST_DIR:-/mnt/hd/Backups/ecommerce-livraria}"
RETENTION_DAYS="${RETENTION_DAYS:-30}"
KEY="${KEY:-$HOME/.ssh/vps_backup}"
STATUS="${STATUS_FILE:-$DEST_DIR/STATUS.txt}"
SSH=(ssh -i "$KEY" -o BatchMode=yes -o IdentitiesOnly=yes -o StrictHostKeyChecking=yes -o ConnectTimeout=20 "root@$VPS_HOST")

mkdir -p "$DEST_DIR"; umask 077
fail() { echo "$(date -Is) FALHA: $*" | tee -a "$DEST_DIR/offsite.log" >&2; echo "FALHA $(date -Is) $*" > "$STATUS"; exit 1; }

NAME="$("${SSH[@]}" latest 2>/dev/null)" || fail "não consegui consultar o backup mais recente no VPS"
[[ "$NAME" =~ ^[0-9]{8}_[0-9]{6}$ ]] || fail "nome de backup inesperado: $NAME"

if [ -f "$DEST_DIR/$NAME/.verified" ]; then
  echo "$(date -Is) $NAME já copiado e verificado" >> "$DEST_DIR/offsite.log"
  echo "OK $(date -Is) último=$NAME (sem novidade)" > "$STATUS"; exit 0
fi

TMP="$DEST_DIR/.incoming-$NAME"; rm -rf "$TMP"; mkdir -p "$TMP"
trap 'rm -rf "$TMP"' EXIT
"${SSH[@]}" get "$NAME" | tar -xf - -C "$TMP" || fail "download de $NAME falhou"
( cd "$TMP/$NAME" && sha256sum -c SHA256SUMS.txt >/dev/null ) || fail "SHA256 de $NAME não confere"
head -c5 "$TMP/$NAME/ecommerce_db.dump" | grep -q PGDMP || fail "ecommerce_db.dump de $NAME inválido"
touch "$TMP/$NAME/.verified"
rm -rf "$DEST_DIR/$NAME"; mv "$TMP/$NAME" "$DEST_DIR/$NAME"

find "$DEST_DIR" -mindepth 1 -maxdepth 1 -type d -name '2*_*' -mtime +"$RETENTION_DAYS" -exec rm -rf {} +
echo "$(date -Is) copiado $NAME ($(du -sh "$DEST_DIR/$NAME" | cut -f1))" >> "$DEST_DIR/offsite.log"
echo "OK $(date -Is) último=$NAME" > "$STATUS"
