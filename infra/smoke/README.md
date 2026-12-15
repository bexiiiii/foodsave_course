# Product Smoke Tests

`product-smoke.sh` verifies public discovery, route estimates, verified
Universal Links metadata, authenticated identity, the cash-only contract,
FoodSave Find read paths, partner SLA policy, analytics data quality and the
admin attribution report against a deployed dev environment. It is read-only
by default and never writes client-side purchase facts.

Run it only with disposable accounts and seeded IDs:

```bash
export CUSTOMER_TOKEN='...'
export ADMIN_TOKEN='...'
export PARTNER_ID='...'
# Optional when dev and production use different share-link hosts.
export SHARE_BASE='https://foodsave.kz'
./infra/smoke/product-smoke.sh
```

To exercise the moderated UGC write flow, first upload a small MP4 to
`ugc-videos` as the disposable customer and export its file id with a completed
test order:

```bash
export COMPLETED_ORDER_ID='...'
export UGC_VIDEO_FILE_ID='...'
./infra/smoke/product-smoke.sh
```

The script does not create orders, payments, or push campaigns. Those require
an explicit seeded test fixture so a smoke run cannot charge a user or pollute
production analytics.
