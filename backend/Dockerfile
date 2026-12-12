# Prism gateway image: Spring Boot gateway + both mock providers (alpha :9001, beta :9002) in one container.
# Build context = repository root:  docker build -f backend/Dockerfile -t prism-gateway .

# ---------- build ----------
FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY backend/.mvn .mvn
COPY backend/mvnw backend/pom.xml ./
RUN chmod +x mvnw && ./mvnw -q -B dependency:go-offline
COPY backend/src src
RUN ./mvnw -q -B -DskipTests package && cp target/prism-gateway.jar /app.jar
# Precompute the router's exemplar embeddings once at build time (saves ~50 s of cold start on 0.1 CPU)
RUN java -jar /app.jar --prism.mode=precompute-exemplars --out=/exemplar-vectors.json

# ---------- runtime ----------
FROM eclipse-temurin:25-jre
RUN apt-get update && apt-get install -y --no-install-recommends python3 curl \
    && rm -rf /var/lib/apt/lists/* && useradd -r -u 10001 prism
WORKDIR /app
COPY --from=build /app.jar /app/prism-gateway.jar
COPY --from=build /exemplar-vectors.json /app/exemplar-vectors.json
COPY mock/ /app/mock/
COPY data/ /app/data/
COPY backend/docker/entrypoint.sh /app/entrypoint.sh
COPY backend/docker/run_mock.py /app/docker/run_mock.py
RUN chmod +x /app/entrypoint.sh && chown -R prism /app
USER prism

ENV PRISM_DATA_DIR=/app/data \
    PRISM_EXEMPLAR_VECTORS=/app/exemplar-vectors.json \
    PRISM_ALPHA_URL=http://127.0.0.1:9001/v1 \
    PRISM_ALPHA_ADMIN_URL=http://127.0.0.1:9001/admin/config \
    PRISM_BETA_URL=http://127.0.0.1:9002/v1 \
    PRISM_BETA_ADMIN_URL=http://127.0.0.1:9002/admin/config \
    PORT=8080 \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=60 -XX:+UseSerialGC -Xss512k -XX:TieredStopAtLevel=1 -XX:+ExitOnOutOfMemoryError --enable-native-access=ALL-UNNAMED"

EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=3s --start-period=90s CMD curl -fs http://127.0.0.1:${PORT}/health || exit 1
ENTRYPOINT ["/app/entrypoint.sh"]
