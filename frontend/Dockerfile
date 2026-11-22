# syntax=docker/dockerfile:1
FROM node:24-alpine AS build
WORKDIR /workspace/frontend

# 使用与本地和 CI 相同的 Node 版本校验和依赖解析配置。
COPY frontend/package.json frontend/pnpm-lock.yaml frontend/.npmrc ./
RUN npm install --global "$(node -p 'require("./package.json").packageManager')" \
    && pnpm install --frozen-lockfile

COPY VERSION /workspace/VERSION
COPY shared /workspace/shared
COPY frontend/index.html frontend/vite.config.ts frontend/tsconfig*.json ./
COPY frontend/public ./public
COPY frontend/src ./src
ENV VITE_API_BASE_URL=/api
RUN pnpm build

FROM node:24-alpine AS server-dependencies
WORKDIR /app
COPY frontend/server/package.json frontend/server/pnpm-lock.yaml ./
RUN npm install --global "$(node -p 'require("./package.json").packageManager')" \
    && pnpm install --prod --frozen-lockfile

FROM node:24-alpine AS runtime
ARG APP_VERSION=local
ARG VCS_REF=unknown
LABEL org.opencontainers.image.source="https://github.com/wangzhijie0602/wallace-whocool" \
    org.opencontainers.image.version="${APP_VERSION}" \
    org.opencontainers.image.revision="${VCS_REF}"
RUN apk add --no-cache su-exec tzdata \
    && addgroup -g 10001 app \
    && adduser -D -u 10001 -G app app \
    && mkdir -p /app/log \
    && chown -R app:app /app
WORKDIR /app
ENV NODE_ENV=production \
    TZ=Asia/Shanghai \
    FRONTEND_HOST=0.0.0.0 \
    FRONTEND_PORT=3000 \
    FRONTEND_LOG_DIR=/app/log \
    BACKEND_URL=http://backend:8080

COPY --from=server-dependencies /app/node_modules ./node_modules
COPY --from=server-dependencies /app/package.json ./package.json
COPY --from=build /workspace/frontend/dist ./dist
COPY frontend/server/server.mjs frontend/server/logging.mjs ./
COPY frontend/docker/entrypoint.sh /usr/local/bin/frontend-entrypoint.sh
RUN chmod 755 /usr/local/bin/frontend-entrypoint.sh
EXPOSE 3000
ENTRYPOINT ["/usr/local/bin/frontend-entrypoint.sh"]
