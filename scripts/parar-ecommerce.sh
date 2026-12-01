#!/usr/bin/env bash
# ==============================================================================
# parar-ecommerce.sh
# Para os containers do projeto E-commerce com segurança
# ==============================================================================

set -e

# Identifica o diretório base do projeto e-commerce
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
if [ -f "$SCRIPT_DIR/../docker-compose.vps.yml" ]; then
    PROJECT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
elif [ -f "$SCRIPT_DIR/e-commerce-livraria/docker-compose.vps.yml" ]; then
    PROJECT_DIR="$SCRIPT_DIR/e-commerce-livraria"
elif [ -f "/home/npd/Downloads/projects/e-commerce-livraria/docker-compose.vps.yml" ]; then
    PROJECT_DIR="/home/npd/Downloads/projects/e-commerce-livraria"
else
    PROJECT_DIR=""
fi

echo "=========================================================="
echo "🛑 Parando containers do E-commerce"
echo "=========================================================="

# Verifica se o Docker está acessível
if ! docker info >/dev/null 2>&1; then
    echo "❌ Erro: Não foi possível conectar ao daemon do Docker."
    exit 1
fi

if [ -n "$PROJECT_DIR" ] && [ -f "$PROJECT_DIR/docker-compose.vps.yml" ]; then
    cd "$PROJECT_DIR"
    echo "📦 Parando serviços via docker compose..."
    docker compose -f "$PROJECT_DIR/docker-compose.vps.yml" stop
else
    RUNNING_ECOMMERCE=$(docker ps -q --filter "name=ecommerce-")
    if [ -n "$RUNNING_ECOMMERCE" ]; then
        echo "📦 Parando containers encontrados..."
        docker stop $RUNNING_ECOMMERCE
    fi
fi

# Assegura que a política de reinício continue 'no'
ECOMMERCE_IDS=$(docker ps -a --filter "name=ecommerce-" -q)
if [ -n "$ECOMMERCE_IDS" ]; then
    docker update --restart=no $ECOMMERCE_IDS >/dev/null 2>&1 || true
fi

echo ""
echo "✅ Todos os containers do E-commerce foram parados."
echo ""
echo "Status atual dos containers E-commerce:"
docker ps -a --filter "name=ecommerce-" --format "table {{.Names}}\t{{.Status}}"
