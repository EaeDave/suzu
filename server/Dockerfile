# Build a static binary, then run it on a small Alpine (its wget is what the
# Coolify health check runs inside the container).
FROM golang:1.27-alpine AS build
WORKDIR /src
COPY go.mod go.sum ./
COPY cmd ./cmd
COPY internal ./internal
RUN CGO_ENABLED=0 go build -trimpath -ldflags="-s -w" -o /out/suzu-server ./cmd/suzu-server

FROM alpine:3
RUN adduser -D -H -u 10001 suzu && mkdir /data && chown suzu /data
COPY --from=build /out/suzu-server /usr/local/bin/suzu-server
USER suzu
# The database file; mount a volume here or every deploy starts empty.
VOLUME /data
ENV PORT=3000 SUZU_DB=/data/suzu.db
EXPOSE 3000
HEALTHCHECK --interval=30s --timeout=5s --start-period=10s CMD wget -qO- http://127.0.0.1:3000/health >/dev/null || exit 1
ENTRYPOINT ["/usr/local/bin/suzu-server"]
