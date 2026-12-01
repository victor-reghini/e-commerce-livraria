#!/usr/bin/env bash
# ==============================================================================
# iniciar-ecommerce.sh
# Inicializa os containers do projeto E-commerce (sem inicialização automática no boot)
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
    echo "❌ Erro: Não foi possível encontrar a pasta do projeto e-commerce-livraria."
    exit 1
fi

COMPOSE_FILE="$PROJECT_DIR/docker-compose.vps.yml"

echo "=========================================================="
echo "🚀 Iniciando containers do E-commerce"
echo "📂 Diretório: $PROJECT_DIR"
echo "📄 Arquivo:   $(basename "$COMPOSE_FILE")"
echo "=========================================================="

# Verifica se o Docker está acessível
if ! docker info >/dev/null 2>&1; then
    echo "❌ Erro: Não foi possível conectar ao daemon do Docker. Verifique se o Docker está em execução."
    exit 1
fi

cd "$PROJECT_DIR"

# Verifica se os containers já foram criados anteriormente
EXISTING=$(docker ps -a --filter "name=ecommerce-" -q)

if [ -n "$EXISTING" ]; then
    echo "📦 Containers já existem. Inicializando com 'docker compose start'..."
    docker compose -f "$COMPOSE_FILE" start
else
    echo "🔨 Containers ainda não existem. Criando com 'docker compose up -d'..."
    docker compose -f "$COMPOSE_FILE" up -d
fi

# Assegura que nenhum container seja configurado para iniciar no boot do sistema
echo "🔒 Garantindo política de reinício manual (restart=no)..."
ECOMMERCE_IDS=$(docker ps -a --filter "name=ecommerce-" -q)
if [ -n "$ECOMMERCE_IDS" ]; then
    docker update --restart=no $ECOMMERCE_IDS >/dev/null
fi

echo ""
echo "✅ Containers do E-commerce em execução:"
docker ps --filter "name=ecommerce-" --format "table {{.Names}}\t{{.Status}}\t{{.Ports}}"

echo ""
echo "💡 Para parar os containers a qualquer momento, execute: ./parar-ecommerce.sh"
