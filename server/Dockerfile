# syntax=docker/dockerfile:1
# Build context: repository root (see compose.yml).

# --- Stage 1: build the Go server ---
FROM golang:1.27-alpine AS server-build
WORKDIR /src
COPY server/go.mod server/go.sum ./
RUN --mount=type=cache,target=/go/pkg/mod go mod download
COPY server/ ./
# PocketBase uses a pure-Go SQLite driver: no CGO needed, static binary.
RUN --mount=type=cache,target=/go/pkg/mod \
    --mount=type=cache,target=/root/.cache/go-build \
    CGO_ENABLED=0 go build -trimpath -ldflags="-s -w" -o /out/todo-server .

# --- Stage 2: runtime ---
# (Phase 2 adds a web build stage whose output replaces pb_public.)
FROM alpine:3.25
RUN apk add --no-cache ca-certificates tzdata wget \
    && addgroup -S app && adduser -S -G app app \
    && mkdir -p /pb/pb_data && chown app:app /pb/pb_data
WORKDIR /pb
COPY --from=server-build /out/todo-server /pb/todo-server
COPY server/pb_public /pb/pb_public
USER app
EXPOSE 8090
VOLUME /pb/pb_data
HEALTHCHECK --interval=10s --timeout=3s --start-period=5s --retries=3 \
    CMD wget -q --spider http://127.0.0.1:8090/api/health || exit 1
ENTRYPOINT ["/pb/todo-server"]
CMD ["serve", "--http=0.0.0.0:8090", "--dir=/pb/pb_data", "--publicDir=/pb/pb_public"]
