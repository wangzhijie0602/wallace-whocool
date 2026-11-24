# syntax=docker/dockerfile:1
FROM eclipse-temurin:21-jdk-jammy AS build
WORKDIR /workspace/backend

COPY VERSION /workspace/VERSION
COPY shared /workspace/shared
COPY backend/gradlew backend/build.gradle backend/settings.gradle ./
COPY backend/gradle ./gradle
COPY backend/src/main ./src/main
RUN --mount=type=cache,target=/root/.gradle \
    sh ./gradlew bootJar --no-daemon --console=plain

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
    && mkdir -p /app/log /app/data \
    && chown -R app:app /app
WORKDIR /app

# JVM 根据可见内存计算堆大小，为非堆内存及同机服务留出空间。
ENV TZ=Asia/Shanghai \
    SPRING_PROFILES_ACTIVE=prod \
    BACKEND_LOG_DIR=/app/log \
    MANYIBAO_KEY_FILE=/app/data/manyibao-accounts.key \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75.0 -Dfile.encoding=UTF-8"

COPY --from=build /workspace/backend/build/libs/*.jar /app/app.jar
COPY backend/docker/entrypoint.sh /usr/local/bin/app-entrypoint.sh
RUN chmod 755 /usr/local/bin/app-entrypoint.sh

EXPOSE 8080
ENTRYPOINT ["/usr/local/bin/app-entrypoint.sh"]
