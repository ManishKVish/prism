# Both Angular apps plus Caddy. Build from the repository root:
#   docker build -f deploy/web.Dockerfile -t prism-web .

FROM node:24-alpine AS build

WORKDIR /build
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci

COPY frontend/ ./
# The console owns "/", the chat client owns "/chat/".
RUN npx ng build prism-console \
    && npx ng build chat-client --base-href /chat/

FROM caddy:2-alpine

COPY deploy/Caddyfile /etc/caddy/Caddyfile
COPY deploy/web-entrypoint.sh /usr/local/bin/web-entrypoint.sh
RUN chmod +x /usr/local/bin/web-entrypoint.sh

COPY --from=build /build/dist/prism-console/browser /srv/console
COPY --from=build /build/dist/chat-client/browser /srv/chat

EXPOSE 80 443
ENTRYPOINT ["/usr/local/bin/web-entrypoint.sh"]
