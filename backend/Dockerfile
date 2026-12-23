# syntax=docker/dockerfile:1
FROM eclipse-temurin:21-jdk-jammy AS build
WORKDIR /workspace/backend

COPY VERSION /workspace/VERSION
COPY shared /workspace/shared
COPY backend/gradlew backend/build.gradle backend/settings.gradle ./
COPY backend/gradle ./gradle
COPY backend/src/main ./src/main
RUN --mount=type=cache,target=/root/.gradle \
    sh ./gradlew bootJar --no-daemon --console=plain \
    && jar tf build/libs/*.jar > /tmp/boot-entries \
    && grep -q '^BOOT-INF/lib/mysql-connector-j-' /tmp/boot-entries \
    && grep -q '^BOOT-INF/lib/flyway-mysql-' /tmp/boot-entries \
    && grep -q '^BOOT-INF/classes/db/mysql/V1__' /tmp/boot-entries \
    && ! grep -Eq '^BOOT-INF/(classes/db/migration/|lib/(postgresql-|flyway-database-postgresql-))' /tmp/boot-entries

FROM eclipse-temurin:21-jre-jammy AS runtime
ARG APP_VERSION=local
ARG VCS_REF=unknown
LABEL org.opencontainers.image.source="https://github.com/wangzhijie0602/wallace-whocool" \
    org.opencontainers.image.version="${APP_VERSION}" \
    org.opencontainers.image.revision="${VCS_REF}"
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl gosu \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --gid 10001 app \
    && useradd --uid 10001 --gid app --no-create-home --shell /usr/sbin/nologin app \
    && mkdir -p /app/log \
    && chown -R app:app /app
WORKDIR /app

# JVM 根据可见内存计算堆大小，为非堆内存及同机服务留出空间。
ENV TZ=Asia/Shanghai \
    SPRING_PROFILES_ACTIVE=prod \
    BACKEND_LOG_DIR=/app/log \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75.0 -Dfile.encoding=UTF-8"

COPY --from=build /workspace/backend/build/libs/*.jar /app/app.jar
COPY backend/docker/entrypoint.sh /usr/local/bin/app-entrypoint.sh
RUN chmod 755 /usr/local/bin/app-entrypoint.sh

EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=6s --start-period=90s --retries=5 \
    CMD ["curl", "--fail", "--silent", "--max-time", "5", "http://127.0.0.1:8080/actuator/health"]
ENTRYPOINT ["/usr/local/bin/app-entrypoint.sh"]
