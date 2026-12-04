# syntax=docker/dockerfile:1
FROM maven:3.9.16-eclipse-temurin-21 AS builder
WORKDIR /app

COPY pom.xml .
COPY src ./src
RUN --mount=type=cache,id=vigo-order-maven,sharing=locked,target=/root/.m2/repository \
    --mount=type=secret,id=maven_settings,target=/root/.m2/settings.xml,required=true \
    mvn -B -ntp -Dmaven.test.skip=true package

FROM eclipse-temurin:21-jre-jammy AS runtime
LABEL logging="true"
ENV LOGGING_VECTOR_MODE=docker
RUN apt-get update \
 && apt-get install -y --no-install-recommends curl \
 && rm -rf /var/lib/apt/lists/* \
 && groupadd --system vigo \
 && useradd --system --create-home --gid vigo vigo
WORKDIR /app
COPY --from=builder --chown=vigo:vigo /app/target/*.jar app.jar
USER vigo:vigo
ENV SPRING_MAIN_BANNER_MODE=off
EXPOSE 8086 8087 50052
HEALTHCHECK --interval=30s --timeout=4s --start-period=45s --retries=3 CMD curl --fail --silent "http://127.0.0.1:${MANAGEMENT_PORT:-8087}/actuator/health" || exit 1
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
