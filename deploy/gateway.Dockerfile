# Gateway image. Build from the repository root:
#   docker build -f deploy/gateway.Dockerfile -t prism-gateway .
#
# Java 27 is new, so the jar is built here instead of on the server.

FROM maven:3.9-eclipse-temurin-27 AS build

WORKDIR /build
COPY backend/pom.xml ./
RUN mvn -B -q dependency:go-offline

COPY backend/src ./src
RUN mvn -B -q package -DskipTests

FROM eclipse-temurin:27-jre

WORKDIR /app
# The named volume is created from this directory, so the ownership set here
# carries over and the non-root user can write the H2 file.
RUN useradd --system --uid 10001 --home /app prism \
    && mkdir -p /app/db \
    && chown -R prism:prism /app

COPY --from=build /build/target/prism-gateway-0.1.0.jar /app/prism.jar

USER prism
EXPOSE 8090

HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 \
    CMD bash -c 'exec 3<>/dev/tcp/127.0.0.1/8090' || exit 1

ENTRYPOINT ["java", "-XX:MaxRAMPercentage=70", "-jar", "/app/prism.jar"]
