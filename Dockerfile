# ==============================================================================
# Multi-stage Dockerfile para E-commerce Backend (Java 25 LTS + Spring Boot 4)
# ==============================================================================

# ------------------------------------------------------------------------------
# Stage 1: Build & Packaging
# ------------------------------------------------------------------------------
FROM maven:3.9.16-eclipse-temurin-25-alpine AS builder

WORKDIR /build

# O Maven Central responde HTTP 429 (Too Many Requests) para IPs compartilhados (runners do CI) e o
# wagon/resolver não repete essa resposta. Por isso o download das dependências roda em laço:
# até 5 tentativas, com espera crescente (15s, 30s, 45s, 60s). Falha real de build continua falhando.
RUN printf '%s\n' '#!/bin/sh' \
      'n=1' \
      'until mvn -B "$@"; do' \
      '  [ "$n" -ge 5 ] && { echo "mvn falhou apos $n tentativas" >&2; exit 1; }' \
      '  echo "mvn falhou (tentativa $n/5); nova tentativa em $((n * 15))s" >&2' \
      '  sleep $((n * 15)); n=$((n + 1))' \
      'done' > /usr/local/bin/mvn-retry && chmod +x /usr/local/bin/mvn-retry

# Caching de dependências Maven
COPY pom.xml .
RUN mvn-retry dependency:go-offline

# Compilação e empacotamento da aplicação
COPY src ./src
RUN mvn-retry clean package -DskipTests

# Extração de camadas do Spring Boot para inicialização ultra-rápida (Layered JAR)
RUN java -Djarmode=tools -jar target/ecommerce-backend-*.jar extract --layers --launcher --destination . --force

# ------------------------------------------------------------------------------
# Stage 2: Runtime Container Enxuto & Seguro
# ------------------------------------------------------------------------------
FROM eclipse-temurin:25-jre-noble

LABEL maintainer="Plataforma E-commerce Multi-Tenant"

# Correções de segurança ainda não incluídas na imagem base (o scan do CI bloqueia sem elas), utilitários mínimos e
# usuário não-root
RUN apt-get update && \
    apt-get upgrade -y && \
    apt-get install -y --no-install-recommends wget curl && \
    rm -rf /var/lib/apt/lists/* && \
    groupadd -r -g 10001 appgroup && useradd -r -u 10001 -g appgroup -s /sbin/nologin appuser

WORKDIR /app

# Cópia das camadas extraídas do Spring Boot JAR
COPY --from=builder /build/dependencies/ ./
COPY --from=builder /build/spring-boot-loader/ ./
COPY --from=builder /build/snapshot-dependencies/ ./
COPY --from=builder /build/application/ ./

# Permissões do usuário não-root
RUN chown -R appuser:appgroup /app
USER 10001:10001

EXPOSE 8080

# Flags da JVM para containers e virtual threads. --enable-native-access: o Netty carrega uma biblioteca nativa, e o
# Java avisa que vai bloquear isso em uma versão futura se não for autorizado.
ENV JAVA_OPTS="-XX:+UseG1GC \
               -XX:MaxRAMPercentage=75.0 \
               -XX:+ExitOnOutOfMemoryError \
               -Djava.security.egd=file:/dev/./urandom \
               --enable-native-access=ALL-UNNAMED \
               -Dspring.threads.virtual.enabled=true"

HEALTHCHECK --interval=15s --timeout=5s --start-period=30s --retries=3 \
  CMD wget -qO- http://localhost:8080/actuator/health | grep -q 'UP' || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS org.springframework.boot.loader.launch.JarLauncher"]

