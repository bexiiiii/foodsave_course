# syntax=docker/dockerfile:1.7

# ──────────────────────────────────────────────────────────────────────────
# Multi-stage Dockerfile, общий для всех 17 сервисов.
# Build:
#   docker build --build-arg SERVICE=order-service -t foodsave/order-service:dev .
# Сервис указывается через --build-arg SERVICE=<gradle-module-name>.
# ──────────────────────────────────────────────────────────────────────────

# ── Stage 1: build ────────────────────────────────────────────────────────
FROM eclipse-temurin:21-jdk-jammy AS build

ARG SERVICE
ENV GRADLE_USER_HOME=/gradle-cache

WORKDIR /workspace

# Layer 1: gradle wrapper и сборочные файлы (кешируется, пока gradle deps не меняются)
COPY gradlew gradlew
COPY gradle gradle
COPY settings.gradle build.gradle ./

# Layer 2: shared модули (нужны всем сервисам)
COPY shared shared

# Layer 3: все сервисы + общий proto.
# Gradle 9 требует существования директорий ВСЕХ проектов из settings.gradle,
# поэтому копируем services целиком; собирается только :services:${SERVICE}.
COPY proto proto
COPY services services

RUN --mount=type=cache,target=/gradle-cache \
    chmod +x gradlew && \
    ./gradlew --no-daemon :services:${SERVICE}:bootJar -x test

# Унифицируем имя jar для следующего стейджа
RUN cp services/${SERVICE}/build/libs/${SERVICE}*.jar /workspace/app.jar

# ── Stage 2: runtime ──────────────────────────────────────────────────────
FROM eclipse-temurin:21-jre-jammy AS runtime

ARG SERVICE
ENV SERVICE_NAME=${SERVICE} \
    SPRING_PROFILES_ACTIVE=prod \
    JAVA_TOOL_OPTIONS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0 -XX:+ExitOnOutOfMemoryError -Djava.security.egd=file:/dev/./urandom"

# Создаём non-root user (UID 10001 — стандарт для restricted PodSecurity)
RUN groupadd --gid 10001 foodsave && \
    useradd  --uid 10001 --gid foodsave --shell /usr/sbin/nologin --create-home foodsave && \
    mkdir -p /app && chown foodsave:foodsave /app

WORKDIR /app

# tini для корректного reaping zombie-процессов + graceful shutdown signal forwarding.
#
# Пакеты берём с зеркала APT_MIRROR: официальные archive/security.ubuntu.com с прод-сервера
# (Казахстан) отвечают частью адресов и на 10–20 КБ/с, списки пакетов качались бы около часа,
# и выкладка выглядела зависшей. Подписи пакетов apt проверяет сам, поэтому подменить пакет
# зеркало не может. Но оно может отдавать старые списки и так придержать обновления
# безопасности (у Ubuntu в них нет срока годности), поэтому:
#   - зеркало только по HTTPS;
#   - если список jammy-security на зеркале старше 7 дней или зеркало недоступно —
#     возвращаем официальные адреса и обновляемся с них, пусть и медленно.
# Таймаут и повторы — чтобы мёртвое соединение обрывалось, а не держало сборку.
ARG APT_MIRROR=https://mirror.hoster.kz/ubuntu
RUN printf 'Acquire::http::Timeout "20";\nAcquire::https::Timeout "20";\nAcquire::Retries "3";\nAcquire::ForceIPv4 "true";\n' \
        > /etc/apt/apt.conf.d/99foodsave-network && \
    cp /etc/apt/sources.list /etc/apt/sources.list.official && \
    sed -i -E "s#https?://(archive|security)\.ubuntu\.com/ubuntu/?#${APT_MIRROR}/#g" /etc/apt/sources.list && \
    ( apt-get update && \
      stamp=$(sed -n 's/^Date: //p' /var/lib/apt/lists/*jammy-security_InRelease | head -1) && \
      [ -n "$stamp" ] && [ $(( $(date +%s) - $(date -d "$stamp" +%s) )) -lt 604800 ] \
      || ( echo "apt mirror unavailable or stale, using the official Ubuntu archive" && \
           cp /etc/apt/sources.list.official /etc/apt/sources.list && apt-get update ) ) && \
    apt-get install -y --no-install-recommends tini ca-certificates curl && \
    rm -rf /var/lib/apt/lists/*

COPY --from=build --chown=foodsave:foodsave /workspace/app.jar /app/app.jar

USER foodsave

# Healthcheck через Spring actuator
HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 \
    CMD for port in 8080 8081 8082 8083 8084 8085 8086 8087 8088 8089 8090 8091 8092 8093 8094 8095 8096 8097 8098 8099; do curl -fsS "http://127.0.0.1:${port}/actuator/health/liveness" && exit 0; done; exit 1

# tini как PID 1 — корректно прокидывает SIGTERM в JVM (graceful shutdown 30s)
ENTRYPOINT ["/usr/bin/tini", "--"]
CMD ["java", "-jar", "/app/app.jar"]
