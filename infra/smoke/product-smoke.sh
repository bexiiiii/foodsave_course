#!/usr/bin/env bash
set -euo pipefail

# End-to-end contract smoke for a disposable dev account. It is read-only by
# default: it never creates orders, payments or fake conversion events.
# Pass explicit completed-order/video values only in a seeded dev environment
# to exercise the optional UGC moderation write flow.
API_BASE="${API_BASE:-https://api.dev.foodsave.kz}"
SHARE_BASE="${SHARE_BASE:-https://foodsave.kz}"
: "${CUSTOMER_TOKEN:?Set CUSTOMER_TOKEN for the customer smoke flow}"
: "${ADMIN_TOKEN:?Set ADMIN_TOKEN for the admin smoke flow}"

json() { curl --silent --show-error --fail-with-body "$@"; }
customer() { json -H "Authorization: Bearer $CUSTOMER_TOKEN" "$@"; }
admin() { json -H "Authorization: Bearer $ADMIN_TOKEN" "$@"; }

echo '[1/8] public discovery and geo estimate'
json "$API_BASE/api/v1/boxes/search?size=1" >/dev/null
json "$API_BASE/api/v1/geo/route?fromLat=51.128&fromLng=71.430&toLat=51.132&toLng=71.445&profile=FOOT" >/dev/null

echo '[2/8] verified Universal Links metadata'
json "$SHARE_BASE/.well-known/apple-app-site-association" >/dev/null
json "$SHARE_BASE/.well-known/assetlinks.json" >/dev/null

echo '[3/8] authenticated identity'
customer "$API_BASE/api/v1/me" >/dev/null

echo '[4/8] cash-only checkout contract'
methods="$(customer "$API_BASE/api/v1/payments/methods")"
printf '%s' "$methods" | jq -e 'type == "array" and length == 1 and .[0] == "CASH"' >/dev/null

echo '[5/8] customer-facing FoodSave Find feeds'
json "$API_BASE/api/v1/find-videos?size=1" >/dev/null
json "$API_BASE/api/v1/find-videos/weekly?size=3" >/dev/null

echo '[6/8] partner SLA decision endpoint'
: "${PARTNER_ID:?Set PARTNER_ID for SLA smoke flow}"
admin "$API_BASE/api/v1/admin/partner-success/$PARTNER_ID/exposure-policy" >/dev/null

echo '[7/8] analytics quality and attribution reads'
admin "$API_BASE/api/v1/admin/analytics/data-quality?days=7" >/dev/null
admin "$API_BASE/api/v1/admin/analytics/attribution?days=7" >/dev/null

echo '[8/8] optional completed-order UGC moderation'
if [[ -n "${COMPLETED_ORDER_ID:-}" && -n "${UGC_VIDEO_FILE_ID:-}" ]]; then
  find_json="$(customer -X POST "$API_BASE/api/v1/find-videos" -H 'Content-Type: application/json' \
    --data "{\"orderId\":\"$COMPLETED_ORDER_ID\",\"videoFileId\":\"$UGC_VIDEO_FILE_ID\",\"caption\":\"smoke test\"}")"
  find_id="$(printf '%s' "$find_json" | jq -r '.id')"
  [[ "$find_id" != "null" && -n "$find_id" ]]
  admin -X PUT "$API_BASE/api/v1/find-videos/admin/$find_id/moderate" -H 'Content-Type: application/json' \
    --data '{"status":"PUBLISHED","note":"smoke test"}' >/dev/null
  echo "  FoodSave Find $find_id submitted and published"
else
  echo '  skipped: set COMPLETED_ORDER_ID and UGC_VIDEO_FILE_ID to exercise moderation'
fi

echo 'Product smoke passed.'
