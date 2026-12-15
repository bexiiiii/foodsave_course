# FoodSave Infrastructure

Полный набор IaC и K8s-манифестов для деплоя 17 сервисов FoodSave в dev/staging/prod.

## Структура

```
.
├── helm/
│   ├── foodsave-service/        # Library chart — один сервис (deploy + svc + cm + hpa + pdb + np)
│   └── umbrella/                # Umbrella chart — все 17 сервисов
│       ├── Chart.yaml
│       ├── values.yaml          # prod-defaults
│       └── values/{dev,staging,prod}.yaml
├── k8s/
│   ├── base/                    # namespaces + cluster-issuer
│   ├── vault/                   # Vault provisioning instructions (kubernetes auth, policies, roles)
│   └── observability/           # otel-collector + prometheus configs
├── terraform/                   # IaC для cloud infra (VPC/DB/Vault/EKS — см. terraform/README.md)
├── postgres/init                # docker-compose init scripts
├── rabbitmq/                    # dev rabbitmq config + definitions.json
├── keycloak/                    # realm-export.json
├── prometheus/                  # scrape-config для dev
└── config-server/               # Spring Cloud Config Server файлы (native profile, dev)
```

## Локальная разработка

### Вариант A — docker-compose (быстрее всего)
```bash
docker compose up -d postgres redis rabbitmq keycloak minio vault config-server
./gradlew :services:order-service:bootRun     # один сервис в IDE
```

### Вариант B — k8s через Skaffold (полный стек)
```bash
# Один раз: создать kind-кластер с локальным registry
kind create cluster --name foodsave
kubectl apply -f k8s/base/namespace.yaml

# Watch-режим: пересобирает образы и катит helm на каждое изменение
skaffold dev --profile=dev --port-forward
```

## Деплой в облако

Pre-req: `kubectl` настроен, `helm` ≥ 3.15, Vault поднят и провижионен (см. `k8s/vault/auth-and-policies.md`).

```bash
helm dependency update helm/umbrella

# Dev (1 реплика, dev keycloak)
helm upgrade --install foodsave-platform helm/umbrella \
    -n foodsave-dev --create-namespace \
    -f helm/umbrella/values.yaml \
    -f helm/umbrella/values/dev.yaml

# Staging
helm upgrade --install foodsave-platform helm/umbrella \
    -n foodsave-staging --create-namespace \
    -f helm/umbrella/values.yaml \
    -f helm/umbrella/values/staging.yaml

# Prod (через CI/CD только)
helm upgrade --install foodsave-platform helm/umbrella \
    -n foodsave-prod --create-namespace \
    -f helm/umbrella/values.yaml \
    -f helm/umbrella/values/prod.yaml \
    --atomic --timeout 10m --wait
```

## Сборка образов

Один Dockerfile (`docker/Dockerfile`) собирает любой из 17 сервисов через `--build-arg SERVICE`:

```bash
docker build --build-arg SERVICE=order-service -t foodsave/order-service:dev .
```

CI/CD автоматически пушит в `ghcr.io/foodsave/<service>:<tag>`.

## Что должно быть на кластере (один раз per cluster)

1. **ingress-nginx**: `helm install ingress-nginx ingress-nginx/ingress-nginx -n ingress-nginx --create-namespace`
2. **cert-manager** + Let's Encrypt issuer: `kubectl apply -f k8s/base/cert-manager-issuer.yaml`
3. **Vault** (HA в prod, dev-mode в dev): см. `k8s/vault/auth-and-policies.md`
4. **otel-collector** + Prometheus + Jaeger: `kubectl apply -f k8s/observability/otel-collector.yaml`
5. **Spring Cloud Config Server**: deployment + Git-backed `application-{profile}.yml`
6. **External-DNS** (опционально): автоматически создаёт DNS-записи по аннотациям Ingress

## Secrets через Vault

Все 17 сервисов получают секреты через Vault Agent injector. См. `k8s/vault/auth-and-policies.md` —
там скрипты для создания policies и role-mapping. В Helm chart это уже включено через
аннотацию `vault.hashicorp.com/agent-inject: true`.

## Observability

Каждый сервис экспортирует:
- **Metrics**: `/actuator/prometheus` → ServiceMonitor → Prometheus
- **Traces**: OTLP gRPC → `otel-collector:4317` → Jaeger
- **Logs**: stdout JSON через `logback-spring.xml` → kubectl/Loki

## Terraform

Cloud infra (VPC, managed Postgres, managed RabbitMQ, S3, EKS) — `terraform/`.
В Phase 2 — только скелет; реальные модули в M3.
