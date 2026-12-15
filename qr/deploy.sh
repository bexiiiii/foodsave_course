#!/usr/bin/env bash
set -euo pipefail

APP_DIR="${APP_DIR:-/opt/foodsave}"
cd "$APP_DIR/qr"

if [[ ! -f .env ]]; then
    echo "Missing $APP_DIR/qr/.env. Copy .env.example and set QR_ADMIN_TOKEN." >&2
    exit 1
fi

docker compose --env-file .env -f compose.prod.yml up -d --build --remove-orphans
docker exec foodsave-nginx nginx -t
docker exec foodsave-nginx nginx -s reload

echo "Waiting for QR API..."
for attempt in {1..20}; do
    if curl -fsS https://qr.foodsave.kz/healthz >/dev/null; then
        echo "FoodSave QR is ready: https://qr.foodsave.kz"
        exit 0
    fi
    sleep 2
done

echo "QR API did not become healthy. Check: docker compose --env-file .env -f compose.prod.yml logs" >&2
exit 1
