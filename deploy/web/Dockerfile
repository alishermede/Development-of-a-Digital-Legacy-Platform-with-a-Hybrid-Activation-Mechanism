# syntax=docker/dockerfile:1
# The web server of the development stand (DIP-40): builds the frontend and serves it with Caddy, which also
# passes /api/v1 to the backend (see Caddyfile). Build context: the repository root, limited by
# Dockerfile.dockerignore. Run through Docker Compose with compose.stand.yaml.

FROM node:22-alpine AS build
# The frontend imports the crypto core from its sources (../crypto-core/src), so both get their dependencies.
WORKDIR /workspace/src
COPY src/crypto-core/package.json src/crypto-core/package-lock.json crypto-core/
COPY src/frontend/package.json src/frontend/package-lock.json frontend/
RUN --mount=type=cache,target=/root/.npm \
    npm ci --prefix crypto-core --no-audit --no-fund \
    && npm ci --prefix frontend --no-audit --no-fund
COPY src/crypto-core/tsconfig.json crypto-core/
COPY src/crypto-core/src crypto-core/src
COPY src/frontend/ frontend/
WORKDIR /workspace/src/frontend
RUN npm run build

FROM caddy:2.11.9-alpine
COPY deploy/web/Caddyfile /etc/caddy/Caddyfile
# The web server's own files: the icon (/favicon.ico), the 404 page and the look they share with /clock. They come
# before the frontend, so a frontend file with the same name (its own favicon.ico, say) replaces them.
COPY deploy/web/static/ /srv/
COPY --from=build /workspace/src/frontend/dist /srv
# The owner's clock of a test stand (/clock): a plain page outside the web application, demo profile only.
COPY deploy/web/clock/ /srv/
# Port 8088 needs no privileges, so Caddy runs as an unprivileged user. Compose gives it a read-only file system
# with temporary /data and /config.
USER nobody
EXPOSE 8088
