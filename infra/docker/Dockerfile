# Generic Dockerfile for all FoodSave Spring Boot services.
# Use: build-push-action context = repo root, file = infra/docker/Dockerfile, build-args: SERVICE=<name>
# Multi-stage: layer caching keeps deps separate from app code → fast rebuilds.
ARG JAVA_VERSION=21

FROM eclipse-temurin:${JAVA_VERSION}-jdk-alpine AS extract
ARG SERVICE
WORKDIR /workspace
COPY services/${SERVICE}/build/libs/*.jar app.jar
RUN java -Djarmode=layertools -jar app.jar extract

FROM eclipse-temurin:${JAVA_VERSION}-jre-alpine
ARG SERVICE
RUN apk add --no-cache curl tini && \
    addgroup -S app && adduser -S -G app app
WORKDIR /app
COPY --from=extract /workspace/dependencies/ ./
COPY --from=extract /workspace/spring-boot-loader/ ./
COPY --from=extract /workspace/snapshot-dependencies/ ./
COPY --from=extract /workspace/application/ ./
USER app
ENV JAVA_OPTS="-XX:+UseG1GC -XX:MaxRAMPercentage=75.0 -XX:+ExitOnOutOfMemoryError" \
    SPRING_PROFILES_ACTIVE=prod
EXPOSE 8080 9090
HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 \
    CMD curl -fsS http://localhost:8080/actuator/health/liveness || exit 1
ENTRYPOINT ["/sbin/tini", "--", "sh", "-c", "exec java $JAVA_OPTS org.springframework.boot.loader.launch.JarLauncher"]
