FROM eclipse-temurin:21-jre-alpine AS runtime
ARG SERVICE_NAME
RUN addgroup -S foodsave && adduser -S foodsave -G foodsave
WORKDIR /app
COPY build/libs/*.jar app.jar
RUN chown -R foodsave:foodsave /app
USER foodsave
EXPOSE 8080 9090
ENV JAVA_OPTS="-XX:+UseG1GC -XX:MaxRAMPercentage=75 --enable-preview"
HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 \
  CMD wget --no-verbose --tries=1 --spider http://localhost:8080/actuator/health || exit 1
ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar /app/app.jar"]
