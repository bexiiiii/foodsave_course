# Vault provisioning для FoodSave

Это рантайм-инструкция. В **dev** запускается через docker-compose (vault dev mode).
В **staging/prod** — провижионится Terraform (см. `infra/terraform/modules/secrets`).

## 1. Kubernetes auth backend

```bash
# Включить kubernetes auth method
vault auth enable kubernetes

# Конфиг — Vault использует TokenReview API кластера для проверки SA-токенов
vault write auth/kubernetes/config \
    kubernetes_host="https://kubernetes.default.svc.cluster.local:443"

# Если Vault вне кластера — задать kubernetes_ca_cert и token_reviewer_jwt
```

## 2. KV v2 secrets engine

```bash
vault secrets enable -version=2 -path=secret kv
```

## 3. Policies per service

Шаблон политики (одна на сервис):

```hcl
# secret/data/foodsave/<service>/* — read only
path "secret/data/foodsave/<service>" {
  capabilities = ["read"]
}
path "secret/data/foodsave/<service>/*" {
  capabilities = ["read"]
}
```

Создание для всех 17 сервисов:

```bash
for svc in api-gateway auth-service user-service partner-service file-service \
           menu-service pos-integration-service box-service geo-service \
           order-service payment-service notification-service commission-service \
           review-service loyalty-service analytics-service advertising-service; do
  cat > /tmp/policy.hcl <<EOF
path "secret/data/foodsave/${svc}" { capabilities = ["read"] }
path "secret/data/foodsave/${svc}/*" { capabilities = ["read"] }
EOF
  vault policy write foodsave-${svc} /tmp/policy.hcl
done
```

## 4. Role mapping (SA → policy)

```bash
for svc in api-gateway auth-service user-service partner-service file-service \
           menu-service pos-integration-service box-service geo-service \
           order-service payment-service notification-service commission-service \
           review-service loyalty-service analytics-service advertising-service; do
  for ns in foodsave-dev foodsave-staging foodsave-prod; do
    vault write auth/kubernetes/role/foodsave-${svc} \
        bound_service_account_names="${svc}" \
        bound_service_account_namespaces="${ns}" \
        policies="foodsave-${svc}" \
        ttl=1h
  done
done
```

После этого Vault Agent injector в Helm chart (vault.hashicorp.com/role: foodsave-<svc>)
будет аутентифицироваться через ServiceAccount, получать токен с правильной policy,
и инжектить `/vault/secrets/app-secrets.env` в pod.

## 5. Минимальный набор секретов на сервис

`secret/data/foodsave/<service>`:

```json
{
  "SPRING_DATASOURCE_USERNAME": "...",
  "SPRING_DATASOURCE_PASSWORD": "...",
  "SPRING_RABBITMQ_USERNAME": "...",
  "SPRING_RABBITMQ_PASSWORD": "...",
  "SPRING_DATA_REDIS_PASSWORD": "..."
}
```

Сервис-специфичные (примеры):

- `pos-integration-service`: `FOODSAVE_POS_POSTER_CLIENT_SECRET`
- `payment-service`: `FOODSAVE_PAYMENT_PAYBOX_SECRET`, `FOODSAVE_PAYMENT_CLOUDPAYMENTS_API_KEY`
- `notification-service`: `MOBIZON_API_KEY`, `SMTP_PASSWORD`, `FCM_SERVICE_ACCOUNT_JSON`
- `geo-service`: `NOMINATIM_BASE_URL`, `NOMINATIM_USER_AGENT` (configuration, not secrets)
- `order-service`: `ORDER_CODE_SECRET`
