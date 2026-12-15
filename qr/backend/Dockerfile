# syntax=docker/dockerfile:1.7
FROM golang:1.23-alpine AS build
WORKDIR /src
COPY go.mod ./
COPY cmd ./cmd
COPY internal ./internal
RUN CGO_ENABLED=0 GOOS=linux go build -trimpath -ldflags="-s -w" -o /out/qr-api ./cmd/server

FROM alpine:3.21
RUN apk add --no-cache ca-certificates && addgroup -g 10001 foodsave && adduser -D -u 10001 -G foodsave foodsave
WORKDIR /app
COPY --from=build --chown=foodsave:foodsave /out/qr-api /app/qr-api
RUN mkdir /data && chown foodsave:foodsave /data
USER foodsave
EXPOSE 8098
HEALTHCHECK --interval=30s --timeout=3s --start-period=5s --retries=3 CMD wget -q -O /dev/null http://127.0.0.1:8098/healthz || exit 1
ENTRYPOINT ["/app/qr-api"]
