#!/usr/bin/env bash
set -euo pipefail

DBS=(
  foodsave_auth foodsave_users foodsave_partners foodsave_menu foodsave_pos
  foodsave_boxes foodsave_orders foodsave_payments foodsave_notifications
  foodsave_geo foodsave_reviews foodsave_loyalty foodsave_analytics
  foodsave_commissions foodsave_files foodsave_advertising
)

for db in "${DBS[@]}"; do
  psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$db" <<-EOSQL
    CREATE EXTENSION IF NOT EXISTS "uuid-ossp";
    CREATE EXTENSION IF NOT EXISTS pgcrypto;
EOSQL
done

# PostGIS only for services that need geo
for db in foodsave_partners foodsave_geo foodsave_advertising; do
  psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$db" <<-EOSQL
    CREATE EXTENSION IF NOT EXISTS postgis;
EOSQL
done
