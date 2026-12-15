# FoodSave.kz — Backend Master Prompt
## Файл 1: Архитектура, Сервисы и Технологический Стек

> **Область применения:** Backend only (Java 21 + Spring Boot 3)
> **Аудитория:** CTO + AI-ассистент (Claude / Cursor / Copilot) для кодогенерации
> **Версия ТЗ:** 1.1 (Апрель 2026)

---

## 1. КОНТЕКСТ ПРОЕКТА

FoodSave.kz — маркетплейс спасения еды (модель Too Good To Go), адаптированный под рынок Казахстана. Платформа является **агрегатором**: множество заведений-партнёров (рестораны, кафе, пекарни) продают излишки еды в виде «боксов» по сниженной цене. Покупатели экономят 50–70%, платформа зарабатывает динамическую комиссию.

**Ключевые бизнес-параметры:**
- Рынок: Казахстан, старт в 1 городе → масштаб на все крупные города РК
- Языки: KZ / RU / EN (i18n на уровне API — locale в заголовках)
- Модель получения: самовывоз (старт), основа для доставки заложена в схеме БД
- Оплата: Visa/Mastercard через PayBox.kz/CloudPayments. Все средства поступают на счёт FoodSave; платформа удерживает % комиссии, остаток (partner_amount) накапливается на внутреннем балансе партнёра и выплачивается через payout (вручную по запросу или авто 1/15 числа)
- Комиссия: динамическая (меняется через Admin без деплоя)

---

## 2. ТЕХНОЛОГИЧЕСКИЙ СТЕК (СТРОГО)

```
Язык:             Java 21 (LTS) — virtual threads (Project Loom) везде
Фреймворк:        Spring Boot 3.x + Spring Cloud 2023.x
БД основная:      PostgreSQL 16 + PostGIS (геолокация)
БД кэш:           Redis 7 (сессии, горячий кэш, pub/sub)
Брокер сообщений: RabbitMQ 3.13+ (async события между сервисами)
Межсервисный RPC:  gRPC (protobuf 3) — ВСЕ внутренние синхронные вызовы
Auth:             Keycloak 24+ (self-hosted на K8s) — FOODSAVE ID
API Gateway:      Spring Cloud Gateway (rate limiting, routing, auth filter)
Service Mesh:     Kubernetes Services + Ingress (NGINX)
Circuit Breaker:  Resilience4j
Миграции БД:      Liquibase (каждый сервис — своя схема)
Файлы:            MinIO (self-hosted S3-compatible)
Мониторинг:       Prometheus + Grafana + ELK Stack
Трейсинг:         OpenTelemetry + Jaeger
Контейнеры:       Docker + Kubernetes (K8s) + Helm Charts
CI/CD:            GitHub Actions + ArgoCD (GitOps)
Config Mgmt:      Spring Cloud Config Server (Git-backed, env profiles)
IaC:              Terraform (cloud infra) + Helm (K8s runtime)
Документация API: OpenAPI 3.0 (Swagger UI на /api-docs)
Тесты:            JUnit 5 + Mockito + Testcontainers + Spring Cloud Contract + Gatling
Security Scan:    OWASP ZAP + OWASP Dependency Check
```

> **ЗАПРЕЩЕНО использовать:** Kafka (заменён на RabbitMQ), Netflix Eureka (заменён на K8s Services), Spring Security JWT напрямую (заменён на Keycloak).

---

## 3. FOODSAVE ID — ЕДИНЫЙ АККАУНТ

Keycloak является единственным источником истины для идентификации. Все сервисы валидируют только JWT токены, выданные Keycloak.

### 3.1 Конфигурация Keycloak

```
Realm:           foodsave
Deployment:      Self-hosted на K8s (Helm chart: codecentric/keycloak)
Clients:         
  - foodsave-mobile   (public client, PKCE)
  - foodsave-web      (confidential client)
  - foodsave-backend  (service account, client credentials)
  
Роли (Realm Roles):
  CUSTOMER     — покупатель мобильного приложения
  PARTNER      — заведение-партнёр (Partner Panel)
  PARTNER_STAFF — сотрудник заведения (без финансов)
  ADMIN        — команда FoodSave (Admin Panel)
  SUPER_ADMIN  — полный доступ + системные настройки
  
Token TTL:
  Access Token:  15 минут
  Refresh Token: 30 дней
  Session:       8 часов (web), 30 дней (mobile с refresh)
```

### 3.2 Custom Attributes в JWT

```json
{
  "sub": "uuid-keycloak-user-id",
  "foodsave_id": "FS-KZ-000001",
  "realm_roles": ["CUSTOMER"],
  "partner_id": "uuid-partner",
  "locale": "ru",
  "phone_verified": true,
  "email_verified": false
}
```

### 3.3 Auth Flow по типу клиента

```
Mobile App:     Authorization Code + PKCE → phone/OTP через Keycloak SPI
                Google Sign-In / Apple Sign-In → Identity Provider в Keycloak
Partner Panel:  Authorization Code (web confidential client)
Admin Panel:    Authorization Code + MFA (TOTP обязательно для ADMIN/SUPER_ADMIN)
Backend→Backend: Client Credentials (service account)
```

### 3.4 Spring Boot интеграция

```java
// Каждый сервис — Resource Server, НЕ Authorization Server
@Configuration
public class SecurityConfig {
    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        return http
            .oauth2ResourceServer(oauth2 -> oauth2
                .jwt(jwt -> jwt.jwtAuthenticationConverter(keycloakConverter())))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/actuator/health").permitAll()
                .requestMatchers("/api/v1/public/**").permitAll()
                .anyRequest().authenticated())
            .build();
    }
}
// application.yml
// spring.security.oauth2.resourceserver.jwt.issuer-uri: http://keycloak:8080/realms/foodsave
```

---

## 4. МИКРОСЕРВИСНАЯ АРХИТЕКТУРА

![Архитектура FoodSave — слои, сервисы, gRPC, шина событий, данные, внешние интеграции](../docs/images/architecture.png)

> Редактируемый источник: [`foodsave-architecture.excalidraw`](../foodsave-architecture.excalidraw) — открыть на excalidraw.com → Open.

### 4.1 Полная карта сервисов

```
┌─────────────────────────────────────────────────────────────────────┐
│                         ВНЕШНИЕ КЛИЕНТЫ                             │
│         Mobile App │ Partner Panel │ Admin Panel │ Landing          │
└────────────────────────────┬────────────────────────────────────────┘
                             │ HTTPS
                    ┌────────▼────────┐
                    │   API GATEWAY   │  Spring Cloud Gateway
                    │  Rate Limit     │  Auth Filter (JWT Keycloak)
                    │  Routing        │  Circuit Breaker
                    └────────┬────────┘
              ┌──────────────┼──────────────────────────┐
              │              │                          │
     ┌────────▼──────┐ ┌─────▼──────┐          ┌───────▼──────┐
     │  auth-service │ │user-service│          │partner-service│
     │  (Keycloak    │ │            │          │               │
     │   Proxy/SPI)  │ └─────┬──────┘          └───────┬───────┘
     └───────────────┘       │ gRPC                    │ gRPC
                             │                         │
     ┌───────────────────────┼─────────────────────────┼───────────┐
     │                       │                         │           │
┌────▼────┐  ┌──────────┐ ┌──▼──────┐ ┌───────────┐ ┌─▼────────┐ │
│menu-svc │  │pos-integ.│ │box-svc  │ │order-svc  │ │payment   │ │
│         │◄─┤ -service │ │         │ │           │ │-service  │ │
└────┬────┘  └──────────┘ └──┬──────┘ └─────┬─────┘ └──────────┘ │
     │ gRPC                   │ gRPC         │ gRPC                │
     └──────┐         ┌───────┘             │                     │
            │         │                     │                     │
     ┌──────▼─────────▼────────┐   ┌────────▼────────┐           │
     │     geo-service         │   │  notification   │           │
     │ (PostGIS + Nominatim)   │   │  -service       │           │
     └─────────────────────────┘   └─────────────────┘           │
                                                                  │
     ┌────────────────────────────────────────────────────────────┘
     │
┌────▼──────┐ ┌────────────┐ ┌────────────┐ ┌─────────────┐ ┌───────────────┐
│review-svc │ │loyalty-svc │ │commission  │ │analytics-svc│ │advertising-svc│
│           │ │            │ │-service    │ │(read replica│ │(NEW)          │
└───────────┘ └────────────┘ └────────────┘ └─────────────┘ └───────────────┘

     ┌────────────┐ ┌─────────────────────────────────────────────┐
     │file-service│ │              RabbitMQ Broker                │
     └────────────┘ │  Exchanges: order.events / partner.events   │
                    │            notification.events / ad.events   │
                    └─────────────────────────────────────────────┘
```

### 4.2 Реестр сервисов

| Сервис | Порт | БД Schema | gRPC Port | Месяц |
|--------|------|-----------|-----------|-------|
| api-gateway | 8080 | — | — | М1 |
| config-server | 8099 | config | 9099 | М1 |
| auth-service | 8081 | auth | 9081 | М1 |
| user-service | 8082 | users | 9082 | М1 |
| partner-service | 8083 | partners | 9083 | М1 |
| menu-service | 8084 | menu | 9084 | М1-2 |
| pos-integration-service | 8085 | pos | 9085 | М1-2 |
| box-service | 8086 | boxes | 9086 | М2 |
| order-service | 8087 | orders | 9087 | М2 |
| payment-service | 8088 | payments | 9088 | М2 |
| notification-service | 8089 | notifications | 9089 | М2 |
| geo-service | 8090 | geo | 9090 | М2 |
| review-service | 8091 | reviews | 9091 | М3 |
| loyalty-service | 8092 | loyalty | 9092 | М3 |
| analytics-service | 8093 | analytics | 9093 | М3 |
| commission-service | 8094 | commissions | 9094 | М2-3 |
| file-service | 8095 | files | 9095 | М1 |
| advertising-service | 8096 | advertising | 9096 | М3 |
| cart-service | 8097 | — (Redis only) | 9097 | М2 |

### 4.3 ОБЯЗАТЕЛЬНЫЕ ДОМЕННЫЕ ПАТТЕРНЫ V1.1

```
- POST /api/v1/orders и POST /api/v1/payments/initiate принимают Idempotency-Key.
  Повтор с тем же ключом возвращает исходный результат, а не создаёт дубликат.
- box-service резервирует остаток только под distributed lock: Redisson RLock на box:{boxId}
  с повторной проверкой в транзакции; допустимая альтернатива — SELECT ... FOR UPDATE SKIP LOCKED.
- Новый заказ проходит через подтверждение партнёром за N минут:
  create order -> reserve box -> initiate payment -> payment completed -> order confirmed
  -> partner confirms/ready -> order completed. Если подтверждение не пришло, срабатывает auto-cancel,
  release box, refund payment, notification обеим сторонам.
- Новые заказы партнёру доставляются через RabbitMQ + WebSocket + push, а в Partner Panel
  должен быть звуковой алерт. Если канал недоступен, сообщение уходит в retry/DLQ.
- box-service хранит расписание бокса: available_days, pickup_from, pickup_to, blackout periods.
- user-service хранит избранное, notification preferences, фильтрованную историю заказов и impact screen.
- partner-service хранит документы для онбординга и роли staff, чтобы партнёр мог делегировать работу.
- analytics-service обязан агрегировать product analytics: boxes_sold_total, revenue_kzt_total,
  active_partners_count, order_confirm_latency, box_fill_rate, cohort_retention,
  funnel_conversions, partner_health_score, churn, partner_ltv.
- Public API versioning строится через path routing: /api/v1 как текущая версия, /api/v2
  заводится в Gateway параллельно с deprecation window для старых клиентов.
```

---

## 5. gRPC КОНТРАКТЫ МЕЖДУ СЕРВИСАМИ

### 5.1 Правила gRPC

```
- Все внутренние синхронные вызовы — ТОЛЬКО gRPC (protobuf 3)
- REST используется ТОЛЬКО для внешних API (через API Gateway)
- Каждый сервис имеет свой .proto файл в /proto директории
- Версионирование: package foodsave.v1.<service>
- Interceptors: AuthInterceptor (передача JWT), TracingInterceptor (OpenTelemetry)
- Deadline: все gRPC вызовы с deadline 5 секунд (настраивается)
- Error codes: использовать стандартные gRPC status codes
```

### 5.2 Ключевые Proto контракты

```protobuf
// proto/user_service.proto
syntax = "proto3";
package foodsave.v1.user;

service UserService {
  rpc GetUser(GetUserRequest) returns (UserResponse);
  rpc GetUsersByIds(GetUsersByIdsRequest) returns (UsersResponse);
  rpc UpdateUserLocale(UpdateLocaleRequest) returns (UserResponse);
}

message GetUserRequest { string user_id = 1; }
message UserResponse {
  string id = 1;
  string foodsave_id = 2;
  string phone = 3;
  string email = 4;
  string locale = 5;
  bool is_active = 6;
}
```

```protobuf
// proto/partner_service.proto
syntax = "proto3";
package foodsave.v1.partner;

service PartnerService {
  rpc GetPartner(GetPartnerRequest) returns (PartnerResponse);
  rpc GetPartnersByCity(GetPartnersByCityRequest) returns (PartnersResponse);
  rpc UpdatePartnerStatus(UpdateStatusRequest) returns (PartnerResponse);
  rpc GetPartnerCommissionRate(GetPartnerRequest) returns (CommissionRateResponse);
}

message PartnerResponse {
  string id = 1;
  string name = 2;
  string city_id = 3;
  PartnerStatus status = 4;
  double latitude = 5;
  double longitude = 6;
  string locale = 7;
  repeated string pos_types = 8;
}

enum PartnerStatus {
  PENDING = 0;
  ACTIVE = 1;
  SUSPENDED = 2;
  REJECTED = 3;
}
```

```protobuf
// proto/box_service.proto
syntax = "proto3";
package foodsave.v1.box;

service BoxService {
  rpc GetBox(GetBoxRequest) returns (BoxResponse);
  rpc ReserveBox(ReserveBoxRequest) returns (ReserveBoxResponse);
  rpc ReleaseBox(ReleaseBoxRequest) returns (google.protobuf.Empty);
  rpc GetBoxesByPartner(GetBoxesByPartnerRequest) returns (BoxesResponse);
}

message ReserveBoxRequest {
  string box_id = 1;
  string order_id = 2;
  int32 quantity = 3;
}
message ReserveBoxResponse {
  bool success = 1;
  int32 remaining_quantity = 2;
  string error_message = 3;
}
```

```protobuf
// proto/order_service.proto
syntax = "proto3";
package foodsave.v1.order;

service OrderService {
  rpc GetOrder(GetOrderRequest) returns (OrderResponse);
  rpc UpdateOrderStatus(UpdateOrderStatusRequest) returns (OrderResponse);
  rpc GetOrdersByPartner(GetOrdersByPartnerRequest) returns (OrdersResponse);
  rpc ValidateOrderCode(ValidateOrderCodeRequest) returns (ValidateOrderCodeResponse);
  rpc ValidatePickupToken(ValidatePickupTokenRequest) returns (PickupOrderResponse);  // QR-скан (FoodSave Pro)
  rpc ConfirmPickup(ConfirmPickupRequest) returns (OrderResponse);                    // staff жмёт «Подтвердить выдачу»
}
```

```protobuf
// proto/commission_service.proto
syntax = "proto3";
package foodsave.v1.commission;

service CommissionService {
  rpc CalculateCommission(CalculateRequest) returns (CommissionResponse);
  rpc GetEffectiveRate(GetRateRequest) returns (RateResponse);
}

message CalculateRequest {
  string partner_id = 1;
  double order_amount = 2;
}
message CommissionResponse {
  double partner_amount = 1;
  double platform_amount = 2;
  double rate_applied = 3;
}
```

```protobuf
// proto/cart_service.proto
syntax = "proto3";
package foodsave.v1.cart;

service CartService {
  rpc GetCart(GetCartRequest) returns (CartResponse);
  rpc ClearCart(ClearCartRequest) returns (Empty);
}

message GetCartRequest { string user_id = 1; }
message ClearCartRequest { string user_id = 1; }
message Empty {}

message CartItem {
  string box_id = 1;
  string partner_id = 2;
  int32 quantity = 3;
  int64 price_cents = 4;        // снапшот цены на момент добавления
  string title_snapshot = 5;
}

message CartResponse {
  string user_id = 1;
  repeated CartItem items = 2;
  int64 total_cents = 3;
  int64 ttl_seconds = 4;        // остаток жизни корзины в Redis
}
```

### 5.X Cart-service — корзина покупателя

```
Назначение: хранить состояние корзины пользователя до момента checkout.

Storage: Redis only (без PostgreSQL).
  Key:   cart:{userId}
  Value: JSON со списком items + lastUpdated
  TTL:   24 часа (sliding — обновляется при каждом write)

REST API (все endpoints — Customer-only):
  GET    /api/v1/cart                  — моя корзина
  POST   /api/v1/cart/items            — добавить { boxId, quantity }
  PATCH  /api/v1/cart/items/{boxId}    — изменить { quantity }
  DELETE /api/v1/cart/items/{boxId}    — удалить позицию
  DELETE /api/v1/cart                  — очистить
  POST   /api/v1/cart/checkout         — оформить заказ(ы)
                                         Idempotency-Key обязателен.

Multi-partner:
  Корзина может содержать боксы из разных заведений (несколько partner_id).
  При checkout cart-service группирует items по partner_id и создаёт ОТДЕЛЬНЫЙ
  Order per partner через order-service.createOrder (для каждого partner — свой
  Idempotency-Key, derive от cart checkout-key + partner_id).

Stock validation:
  - При add/patch — gRPC box-service.GetBox: проверяем status=AVAILABLE и
    quantityAvailable >= requested. При нехватке — 409 Conflict.
  - На стороне корзины НЕ резервируем остаток; реальная атомарная резервация
    происходит в order-service.create() уже после checkout.
  - **При GET /cart всегда происходит revalidation:** для каждой позиции делается
    gRPC box-service.GetBox. Если бокс UNAVAILABLE / SOLD_OUT / ARCHIVED, или
    quantityAvailable < cart_quantity — позиция помечается флагом
    `unavailable=true` и `reason` (sold_out / partner_inactive / quantity_changed
    / pickup_window_expired), но НЕ удаляется автоматически (UI отображает её
    серым + кнопку «remove»).
  - **POST /cart/checkout откажет (HTTP 409 CART_HAS_UNAVAILABLE) если хотя бы
    одна позиция unavailable=true.** Клиент должен сначала удалить/обновить эти
    позиции, затем повторить checkout.
  - Цена в карточке (price_cents) — снапшот на момент добавления. Если в боксе
    цена изменилась — позиция помечается `priceChanged=true, currentPrice=...`,
    и checkout пройдёт по актуальной цене бокса (cart-service пересчитывает
    total и передаёт актуальную цену в order-service).

Cart abuse protection (см. 03_SECURITY_AND_STANDARDS.md):
  - rate-limit: max 60 add/patch операций / 5 минут / user (Redis counter)
  - max 20 разных box'ов в корзине одного пользователя
  - max quantity per box = box.quantityAvailable (не больше)
  - TTL 24h: брошенные корзины авто-удаляются без cron'а

Эвенты:
  Не публикует свои события. Аналитика брошенных корзин — отдельный задел
  для Phase 4 (через keyspace notifications Redis на expire).
```

---

## 6. БАЗА ДАННЫХ — МУЛЬТИАРЕНДНОСТЬ (АГРЕГАТОР)

### 6.1 Принцип изоляции для агрегатора

Так как FoodSave является **агрегатором со многими партнёрами**, БД спроектирована с учётом:
- Row-level security через `partner_id` (каждый запрос партнёра фильтрует по его ID)
- Отдельная schema для каждого микросервиса (не единая монолитная БД)
- Индексы по `partner_id` и `city_id` на всех ключевых таблицах
- Партиционирование таблицы `orders` по дате (RANGE partitioning)

### 6.2 Ключевые схемы

```sql
-- schema: partners
CREATE TABLE partners (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    keycloak_user_id UUID NOT NULL UNIQUE,           -- связь с Keycloak
    foodsave_id VARCHAR(20) NOT NULL UNIQUE,         -- FS-KZ-000001
    name VARCHAR(255) NOT NULL,
    slug VARCHAR(255) NOT NULL UNIQUE,               -- для URL
    city_id UUID NOT NULL REFERENCES cities(id),
    category_id UUID REFERENCES categories(id),
    status partner_status_enum NOT NULL DEFAULT 'PENDING',
    commission_rate_override DECIMAL(5,2),           -- NULL = глобальная
    address TEXT,
    latitude DECIMAL(10, 8),
    longitude DECIMAL(11, 8),
    geo_point GEOGRAPHY(POINT, 4326),                -- PostGIS
    pos_type VARCHAR(50),                            -- 'poster', 'jowi', NULL
    pos_credentials JSONB,                           -- зашифровано
    locale VARCHAR(5) DEFAULT 'ru',
    is_active BOOLEAN DEFAULT false,
    created_at TIMESTAMPTZ DEFAULT NOW(),
    updated_at TIMESTAMPTZ DEFAULT NOW()
);
CREATE INDEX idx_partners_city ON partners(city_id);
CREATE INDEX idx_partners_status ON partners(status);
CREATE INDEX idx_partners_geo ON partners USING GIST(geo_point);

-- schema: partners (мультиязычность)
CREATE TABLE partner_translations (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    partner_id UUID NOT NULL REFERENCES partners(id) ON DELETE CASCADE,
    locale VARCHAR(5) NOT NULL,                      -- 'ru', 'kz', 'en'
    name VARCHAR(255) NOT NULL,
    description TEXT,
    UNIQUE(partner_id, locale)
);

-- schema: orders (партиционирование)
CREATE TABLE orders (
    id UUID NOT NULL DEFAULT gen_random_uuid(),
    partner_id UUID NOT NULL,
    customer_id UUID NOT NULL,
    box_id UUID NOT NULL,
    quantity INT NOT NULL DEFAULT 1,
    total_amount DECIMAL(10, 2) NOT NULL,
    partner_amount DECIMAL(10, 2) NOT NULL,
    platform_amount DECIMAL(10, 2) NOT NULL,
    commission_rate DECIMAL(5, 2) NOT NULL,
    status order_status_enum NOT NULL DEFAULT 'PENDING',
    order_code VARCHAR(8),                           -- FALLBACK к QR: 6-знач. код самовывоза (a-z0-9 без 0/O/1/I/L)
    order_code_hash VARCHAR(64),                     -- SHA-256 от code+partner_id (поиск/защита от утечки)
    order_code_expires_at TIMESTAMPTZ,               -- pickup_window_end + 15 мин
    pickup_token_version INT NOT NULL DEFAULT 1,     -- bump → инвалидация ранее выданных QR-токенов заказа
    pickup_window_start TIMESTAMPTZ,
    pickup_window_end TIMESTAMPTZ,
    payment_id UUID,
    created_at TIMESTAMPTZ DEFAULT NOW(),
    updated_at TIMESTAMPTZ DEFAULT NOW(),
    PRIMARY KEY (id, created_at)
) PARTITION BY RANGE (created_at);
CREATE INDEX idx_orders_partner ON orders(partner_id, created_at);
CREATE INDEX idx_orders_customer ON orders(customer_id);
CREATE INDEX idx_orders_status ON orders(status);
-- Уникальность кода в окне активной выдачи: один и тот же код не может действовать у одного партнёра одновременно
CREATE UNIQUE INDEX uq_orders_active_code ON orders(partner_id, order_code)
    WHERE status IN ('CONFIRMED', 'READY');
```

### 6.X Самовывоз заказа — QR (основной) + код (fallback)

После оформления заказа клиенту в Customer App показывается **QR-код**.
Сотрудник партнёрского заведения сканирует его в приложении **FoodSave Pro**
(роли: PARTNER_OWNER / PARTNER_MANAGER / PARTNER_STAFF), видит детали заказа,
жмёт «Подтвердить выдачу» — заказ переходит в `COMPLETED` (выдан).

**Содержимое QR — короткоживущий подписанный токен (НЕ статический id):**

```
pickup_token = BASE64URL( payload ) + "." + BASE64URL( HMAC_SHA256(secret, payload) )
payload = { oid: <order_id>, pid: <partner_id>, v: <pickup_token_version>,
            exp: <pickup_window_end + 15 мин> }
```

- Подпись и проверка — на стороне order-service (`PICKUP_TOKEN_SECRET`, ротация по `kid`).
- Токен невалиден если: истёк `exp`, `v != orders.pickup_token_version`,
  заказ не в статусе `CONFIRMED|READY`, `pid` не совпадает с заведением сотрудника.
- Revocation: bump `orders.pickup_token_version` → старые QR мертвы (повторный показ/скрин).
- Rate-limit проверки: 10 сканов / мин / сотрудник (Redis counter), как у order_code.

**Fallback — order_code:** если камеры нет / QR повреждён, сотрудник вводит
6-значный `order_code` вручную. Та же серверная валидация и тот же переход статуса.

**Поток выдачи:**

```
Customer App: order COMPLETED-оплата → показать QR (pickup_token)
   │
FoodSave Pro (staff) сканирует QR
   │  POST /api/v1/partner/pickup/scan { token }   (или { orderCode } — fallback)
   ▼
order-service: verify HMAC + exp + version + статус + partner-scope
   │  ok → вернуть OrderDetails (позиции, сумма, окно выдачи)
   ▼
FoodSave Pro: показать заказ → staff жмёт «Подтвердить выдачу»
   │  POST /api/v1/partner/pickup/confirm { orderId }
   ▼
order-service: status → COMPLETED, completed_at=now, событие order.completed
   ▼
Customer push: «Заказ выдан». Партнёр: заказ уходит из активной очереди.
```

```sql
-- ────────────────────────────────────────────────────────────────
-- Денежный учёт: внутренний ledger партнёра + payouts (вывод средств)
-- ────────────────────────────────────────────────────────────────

-- Реквизиты для выплат (один активный набор на партнёра)
CREATE TABLE partner_payout_accounts (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    partner_id      UUID NOT NULL UNIQUE,
    bank_name       VARCHAR(255) NOT NULL,
    iban            VARCHAR(34)  NOT NULL,            -- KZ...
    bin             VARCHAR(12)  NOT NULL,            -- БИН/ИИН
    beneficiary     VARCHAR(255) NOT NULL,
    currency        CHAR(3)      NOT NULL DEFAULT 'KZT',
    is_verified     BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

-- Лента начислений/списаний партнёру (источник истины баланса)
CREATE TABLE partner_ledger (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    partner_id      UUID NOT NULL,
    entry_type      VARCHAR(24) NOT NULL,             -- ORDER_CREDIT, REFUND_DEBIT, PAYOUT_DEBIT, ADJUSTMENT, FEE
    amount          DECIMAL(12,2) NOT NULL,           -- положительное число; знак из entry_type
    direction       CHAR(1) NOT NULL,                 -- 'C' credit (+баланс) / 'D' debit (-баланс)
    related_order_id   UUID,                          -- если связана с заказом
    related_payout_id  UUID,                          -- если связана с выводом
    available_at    TIMESTAMPTZ NOT NULL,             -- T+3 для CREDIT по заказу; NOW для прочего
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_partner_ledger_partner ON partner_ledger(partner_id, created_at);
CREATE INDEX idx_partner_ledger_avail   ON partner_ledger(partner_id, available_at);

-- Запросы на вывод средств
CREATE TABLE partner_payouts (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    partner_id      UUID NOT NULL,
    amount          DECIMAL(12,2) NOT NULL,
    fee             DECIMAL(12,2) NOT NULL DEFAULT 0, -- комиссия банка (например, 250 ₸)
    net_amount      DECIMAL(12,2) NOT NULL,           -- к зачислению на счёт партнёра = amount − fee
    status          VARCHAR(16) NOT NULL DEFAULT 'REQUESTED',
                                                     -- REQUESTED, APPROVED, PAID, REJECTED, FAILED
    payout_account_id UUID NOT NULL REFERENCES partner_payout_accounts(id),
    requested_by    UUID NOT NULL,                   -- партнёр пользователь
    approved_by     UUID,                            -- admin
    bank_reference  VARCHAR(255),                    -- ID/референс банковского перевода
    reject_reason   VARCHAR(500),
    requested_at    TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    processed_at    TIMESTAMPTZ
);
CREATE INDEX idx_partner_payouts_status ON partner_payouts(status, requested_at);
CREATE UNIQUE INDEX uq_partner_one_active_payout
    ON partner_payouts(partner_id) WHERE status IN ('REQUESTED', 'APPROVED');

-- schema: menu (многоарендность)
CREATE TABLE menu_items (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    partner_id UUID NOT NULL,                        -- ОБЯЗАТЕЛЬНО
    external_pos_id VARCHAR(255),                    -- ID в POS системе
    sku VARCHAR(100),
    category_id UUID,
    price DECIMAL(10, 2) NOT NULL,
    is_available BOOLEAN DEFAULT true,
    calories INT,
    pos_sync_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ DEFAULT NOW()
);
CREATE INDEX idx_menu_partner ON menu_items(partner_id);
CREATE INDEX idx_menu_pos ON menu_items(partner_id, external_pos_id);

-- schema: menu (мультиязычность)
CREATE TABLE menu_item_translations (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    menu_item_id UUID NOT NULL REFERENCES menu_items(id) ON DELETE CASCADE,
    locale VARCHAR(5) NOT NULL,
    name VARCHAR(255) NOT NULL,
    description TEXT,
    UNIQUE(menu_item_id, locale)
);
```

### 6.3 Liquibase конвенция

```
Каждый сервис:  src/main/resources/db/changelog/
  db.changelog-master.yaml
  changes/
    v1.0.0__init_schema.sql
    v1.0.1__add_indexes.sql
    v1.1.0__add_translations.sql

Правила:
- Версия строго семантическая: vMAJOR.MINOR.PATCH
- НИКАКИХ DROP без предварительного rename + migration period
- Каждое изменение — отдельный файл
- rollback секция обязательна для destructive changes
```

---

## 7. RabbitMQ — СОБЫТИЯ МЕЖДУ СЕРВИСАМИ

![Сага заказа/оплаты — checkout → reserve (Redisson lock) → split-оплата Paylink → webhook → payment.completed → order code](../docs/images/saga.png)

> Редактируемый источник: [`foodsave-order-saga.excalidraw`](../foodsave-order-saga.excalidraw) — открыть на excalidraw.com → Open.

### 7.1 Конфигурация

```
Exchanges (topic):
  order.events        — события заказов
  partner.events      — события партнёров (регистрация, статус)
  notification.events — очередь для notification-service
  ad.events           — события рекламного сервиса
  payment.events      — события оплаты

Queues (durable: true, auto-delete: false):
  order.created          → notification-service, analytics-service, loyalty-service
  order.completed        → analytics-service, partner-service (stats)
  order.cancelled        → payment-service (refund), notification-service
  partner.approved       → notification-service
  payment.completed      → order-service (update status)
  payment.failed         → order-service, notification-service
  ad.impression.track    → advertising-service
  
Dead Letter Exchange:  dlx.foodsave (все неудачные сообщения)
Retry policy:          3 попытки, exponential backoff (1s, 5s, 30s)
Message TTL:           24 часа (затем в DLX)
DLQ convention:        каждая критичная очередь имеет x-dead-letter-exchange=dlx.foodsave
                       и отдельный routing key вида <queue>.dlq; poison messages не теряются.
```

### 7.2 Event структуры

```java
// Базовый Event
public record FoodSaveEvent(
    String eventId,         // UUID
    String eventType,       // "ORDER_CREATED"
    String version,         // "1.0"
    Instant occurredAt,
    Object payload
) {}

// Order Events
public record OrderCreatedEvent(
    String orderId,
    String customerId,
    String partnerId,
    String boxId,
    BigDecimal totalAmount,
    String locale
) {}

public record OrderStatusChangedEvent(
    String orderId,
    String partnerId,
    String customerId,
    OrderStatus previousStatus,
    OrderStatus newStatus
) {}
```

---

## 8. СЕРВИС РЕКЛАМЫ (advertising-service) — НОВЫЙ

### 8.1 Функциональность

```
1. Баннерная реклама в приложении
   - Управление рекламными кампаниями (CRUD)
   - Показ баннеров на главном экране / экране заведения
   - A/B тестирование баннеров

2. Push-уведомления рекламного характера
   - Таргетированные push через notification-service
   - Расписание кампаний (cron-based)
   - Ограничение частоты (frequency capping): макс N push/неделю на пользователя

3. Таргетированные предложения по геолокации
   - Гео-фенсинг: если пользователь в радиусе R от партнёра → push/баннер
   - Интеграция с geo-service для расчёта близости
   - Горячие предложения: автотриггер при остатке боксов < threshold
```

### 8.2 Схема БД (schema: advertising)

```sql
CREATE TABLE ad_campaigns (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    partner_id UUID,                                 -- NULL = FoodSave-собственная
    title VARCHAR(255) NOT NULL,
    type ad_type_enum NOT NULL,                      -- BANNER, PUSH, GEO_PUSH
    status ad_status_enum DEFAULT 'DRAFT',           -- DRAFT, ACTIVE, PAUSED, ENDED
    target_roles TEXT[] DEFAULT ARRAY['CUSTOMER'],   -- роли аудитории
    target_city_ids UUID[],                          -- NULL = все города
    geo_lat DECIMAL(10,8),                           -- для GEO_PUSH
    geo_lng DECIMAL(11,8),                           -- для GEO_PUSH
    geo_radius_meters INT DEFAULT 1000,
    frequency_cap_per_week INT DEFAULT 2,
    start_at TIMESTAMPTZ,
    end_at TIMESTAMPTZ,
    budget DECIMAL(10,2),
    spent DECIMAL(10,2) DEFAULT 0,
    created_at TIMESTAMPTZ DEFAULT NOW()
);

CREATE TABLE ad_banners (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    campaign_id UUID NOT NULL REFERENCES ad_campaigns(id),
    placement ad_placement_enum NOT NULL,            -- HOME_TOP, PARTNER_PAGE, SEARCH
    image_url TEXT NOT NULL,
    deep_link TEXT,                                  -- /partner/uuid или /box/uuid
    locale VARCHAR(5) DEFAULT 'ru',
    weight INT DEFAULT 100                           -- для A/B тестирования
);

CREATE TABLE ad_impressions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    campaign_id UUID NOT NULL,
    user_id UUID NOT NULL,
    placement VARCHAR(50),
    impressed_at TIMESTAMPTZ DEFAULT NOW()
) PARTITION BY RANGE (impressed_at);

CREATE INDEX idx_ad_campaigns_active ON ad_campaigns(status, start_at, end_at)
    WHERE status = 'ACTIVE';
```

### 8.3 gRPC API

```protobuf
// proto/advertising_service.proto
syntax = "proto3";
package foodsave.v1.advertising;

service AdvertisingService {
  rpc GetActiveBanners(GetBannersRequest) returns (BannersResponse);
  rpc TrackImpression(TrackImpressionRequest) returns (google.protobuf.Empty);
  rpc GetGeoTargetedAds(GeoTargetRequest) returns (AdsResponse);
}

message GetBannersRequest {
  string placement = 1;    // HOME_TOP, PARTNER_PAGE
  string locale = 2;
  string city_id = 3;
  string user_id = 4;
}

message GeoTargetRequest {
  double latitude = 1;
  double longitude = 2;
  string user_id = 3;
  string city_id = 4;
}
```

---

## 9. POS INTEGRATION — АДАПТЕРНАЯ АРХИТЕКТУРА

```java
// Интерфейс — НЕ МЕНЯЕТСЯ
public interface IPosAdapter {
    String getPosName();                              // "poster" | "jowi" | "iiko"
    List<MenuItem> fetchMenu(String partnerId);       // Полное меню из POS
    List<MenuItem> fetchLowStock(String partnerId);   // Позиции с низким остатком
    boolean syncOrder(Order order);                   // Записать заказ в POS
    ConnectionStatus testConnection(PosCredentials credentials);
}

// Регистрация через Spring
@Component
public class PosAdapterRegistry {
    private final Map<String, IPosAdapter> adapters;
    
    public PosAdapterRegistry(List<IPosAdapter> adapterList) {
        this.adapters = adapterList.stream()
            .collect(Collectors.toMap(IPosAdapter::getPosName, a -> a));
    }
    
    public IPosAdapter getAdapter(String posName) {
        return Optional.ofNullable(adapters.get(posName))
            .orElseThrow(() -> new PosAdapterNotFoundException(posName));
    }
}

// Добавление новой POS = только новый @Component, старый код не трогаем
@Component public class PosterAdapter implements IPosAdapter { ... }
@Component public class JowiAdapter   implements IPosAdapter { ... }
@Component public class IikoAdapter   implements IPosAdapter { ... }
```

> **Зачем POS-интеграция:** FoodSave тянет из POS партнёра **только меню/номенклатуру
> и остатки** — чтобы партнёр не заводил позиции для surprise-box вручную. Заказы
> FoodSave в POS НЕ пишем (`syncOrder` для Jowi/iiko = no-op): продажа сюрприз-бокса
> учитывается в FoodSave-ledger, не в кассе партнёра. Только pull, не push.

### 9.1 Jowi adapter

- **API:** Jowi Open API, REST/JSON, base `https://api.jowi.club/v3`.
- **Auth:** `api_key` + `sig = HMAC_SHA1(secret, api_key)` в query/headers каждого запроса.
- **Используем:** `GET /restaurants` (привязка партнёра), `GET /restaurants/{id}/menu`
  → mapping в `MenuItem` (name, price, category, в наличии). `fetchLowStock` — из остатков, если ресторан их отдаёт; иначе пусто.
- **Конфиг (Vault/config-server):** `foodsave.pos.jowi.api-key`, `.secret`, `.base-url`.
- Точные поля ответа сверять по актуальной doc Jowi перед impl.

### 9.2 iiko adapter

- **API:** iikoCloud (iikoTransport) API, base `https://api-ru.iiko.services`.
- **Auth:** `POST /api/1/access_token { apiLogin }` → Bearer-токен (TTL ~1 ч, кэшировать в Redis).
- **Используем:** `POST /api/1/organizations` (organizationId партнёра),
  `POST /api/1/nomenclature { organizationId }` → блюда/группы/модификаторы → `MenuItem`.
  Остатки — `POST /api/1/stop_lists` (stop-list = нет в наличии). Заказы не отправляем.
- **Конфиг:** `foodsave.pos.iiko.api-login`, `.base-url`; токен — внутренний кэш.
- iiko отдаёт большую номенклатуру — синк инкрементальный по `revision`, не каждый раз полный.

| POS | Протокол | Сложность | Спринт |
|-----|----------|-----------|--------|
| Poster POS | REST API (JSON) | Низкая | Месяц 2, Нед 5-6 |
| Jowi | REST API (JSON) | Средняя | Месяц 3, Нед 9-10 |
| CSV/Excel (fallback) | File Upload | Низкая | Месяц 2, Нед 5 |
| iiko | iikoCloud REST (Bearer) | Средняя | Месяц 3, Нед 11-12 |
| R-Keeper | XML-RPC / SDK | Высокая | После v1 |

---

## 10. API GATEWAY — КОНФИГУРАЦИЯ

```yaml
# application.yml для api-gateway
spring:
  cloud:
    gateway:
      routes:
        - id: user-service
          uri: lb://user-service
          predicates:
            - Path=/api/v1/users/**
          filters:
            - AuthFilter           # Валидация JWT через Keycloak
            - RateLimiter=100,60   # 100 req/60 сек на клиента
            
        - id: partner-service
          uri: lb://partner-service
          predicates:
            - Path=/api/v1/partners/**
          filters:
            - AuthFilter
            - RateLimiter=1000,60  # Партнёры — выше лимит
            
        - id: order-service
          uri: lb://order-service
          predicates:
            - Path=/api/v1/orders/**
          filters:
            - AuthFilter
            - CircuitBreaker=orderCB
            
      default-filters:
        - DedupeResponseHeader=Access-Control-Allow-Credentials Access-Control-Allow-Origin
        - AddResponseHeader=X-FoodSave-Version, 1.0
        
# Rate limiting для OTP (строго)
# /api/v1/auth/otp: 3 req/5 минут на IP
```

---

## 11. НЕФУНКЦИОНАЛЬНЫЕ ТРЕБОВАНИЯ

| Метрика | Целевое значение |
|---------|-----------------|
| API Response Time (p95) | < 200ms (чтение) / < 500ms (запись) |
| API Response Time (p99) | < 1000ms |
| Uptime SLA | 99.9% (≤ 8.7 ч простоя в год) |
| Одновременных пользователей | 10 000+ без деградации |
| Пиковая нагрузка | 1000 req/sec через API Gateway |
| Синхронизация POS меню | < 30 секунд |
| Test Coverage (критические сервисы) | ≥ 80% |
| Минимальные реплики prod | 2 реплики на каждый сервис |
| PostgreSQL backup | Ежедневный snapshot в MinIO/S3, хранение 30 дней |

### Автомасштабирование K8s HPA

```yaml
apiVersion: autoscaling/v2
kind: HorizontalPodAutoscaler
spec:
  minReplicas: 2
  maxReplicas: 10
  metrics:
    - type: Resource
      resource:
        name: cpu
        target:
          type: Utilization
          averageUtilization: 70
```

---

## 12. ВНЕШНИЕ ИНТЕГРАЦИИ

| Сервис | Назначение | Приоритет | Месяц |
|--------|------------|-----------|-------|
| Keycloak (self-hosted) | FOODSAVE ID, Auth | Обязательно | М1 |
| OpenStreetMap Nominatim | Геокодирование адресов (backend, Redis cache) | Обязательно | М1 |
| MapLibre | Отрисовка OpenStreetMap-карт в web/Flutter клиентах | Обязательно | М1 |
| Firebase FCM | Push iOS + Android | Обязательно | М2 |
| Mobizon | SMS OTP (КЗ провайдер) | Обязательно | М1 |
| PayBox.kz / CloudPayments | Visa/MC, единый получатель FoodSave (внутренний ledger для партнёров) | Обязательно | М2 |
| Банковский H2H / API Halyk/Kaspi | Исполнение payout-переводов партнёрам (KZT IBAN) | Обязательно | М3 |
| SendGrid / SMTP | Email уведомления | Обязательно | М2 |
| MinIO | Хранилище файлов (self-hosted S3) | Обязательно | М1 |
| Poster POS | Адаптер #1 | Старт | М2 |
| Jowi POS | Адаптер #2 | 2й этап | М3 |
| Cloudflare | CDN, DDoS защита | Обязательно | Деплой |

### 12.1 Дополнительные продуктовые контуры

```
- box-service: фильтрация по категории, цене, рейтингу, времени самовывоза и тегам.
- cart-service: корзина покупателя (Redis-backed, TTL 24h). Один пользователь — одна корзина. Multi-partner: одна корзина может содержать боксы из разных заведений; при checkout создаётся отдельный Order per partner.
- user-service: favorites, notification preferences, order history filters, impact screen.
- partner-service: onboarding documents, staff management, blackout calendar, IBAN validation.
- order-service: idempotent create/cancel flows, partner timeout confirmation, refunds.
- payment-service: webhook deduplication по payment_external_id + status, retry-safe processing.
- analytics-service: customer retention, funnel, revenue breakdown, box fill rate, partner health.
- notification-service: partner order alert with WebSocket, SMS fallback and audio cue.
- security-baseline: audit_log table, account takeover alerts, Vault-backed secrets, transaction/outbox guarantees.
```

---

## 13. СТАНДАРТЫ КОДА (ОБЯЗАТЕЛЬНЫ)

```
Именование пакетов: kz.foodsave.<service-name>.<layer>
  Пример: kz.foodsave.orderservice.domain.model

Слои (Clean Architecture):
  api/        — REST controllers, gRPC service impl, DTOs, mappers
  domain/     — бизнес-сущности, value objects, доменные сервисы
  application/ — use cases, ports (interfaces)
  infrastructure/ — JPA repositories, external clients, adapters

Конфигурация:
  НЕТ секретам в коде — только K8s Secrets / Vault
  Все настройки через application.yml + Spring Config Server
  Разные profiles: local / dev / staging / prod

API versioning:
  Канонический формат внешнего REST — path versioning (/api/v1, /api/v2)
  Через Gateway можно держать v1 и v2 параллельно во время миграции клиентов

Soft delete:
  Единый стандарт — deleted_at TIMESTAMPTZ NULL во всех сервисах
  is_deleted допускается только как legacy-поле в адаптерах и не должен быть единственным признаком

Логирование:
  SLF4J + Logback + structured JSON (для ELK)
  MDC: добавлять traceId, userId, partnerId в каждый request
  НЕ логировать: пароли, токены, номера карт, OTP коды

Idempotency:
  Все retry-safe POST запросы принимают Idempotency-Key и сохраняют result hash / response 24 часа
  Повторный запрос должен вернуть исходный ответ без повторного сайд-эффекта

Distributed locking:
  reserveBox() и любые критичные write-paths по stock/slots используют Redisson RLock
  либо SQL блокировку SELECT ... FOR UPDATE SKIP LOCKED; optimistic update без защиты запрещён

OpenAPI:
  Каждый REST эндпоинт — аннотации @Operation, @ApiResponse
  Swagger UI доступен на /api-docs (dev/staging, НЕ prod)

Transactions:
  Все критичные write-paths выполняются в явных DB transactions; событие наружу публикуется через outbox pattern.
  Для денежных и inventory-операций запрещены "fire-and-forget" сайд-эффекты вне транзакции.

Graceful shutdown:
  K8s preStop обязателен, terminationGracePeriodSeconds должен позволять дренировать HTTP/gRPC/WebSocket
  и завершить RabbitMQ consumers без потери in-flight сообщений

Business metrics:
  Все ключевые продуктовые метрики экспортируются в Prometheus/Grafana:
  boxes_sold_total, revenue_kzt_total, active_partners_count, box_fill_rate,
  order_confirm_latency_seconds, refund_rate, dispute_open_total
```

---

## 14. FOODSAVE PRO — UNIFIED BACKEND ДЛЯ MULTI-ROLE APP

Customer Mobile = отдельный app, использует существующие REST endpoints.
**FoodSave Pro** = единое мобильное/web приложение, обслуживающее PARTNER_OWNER /
PARTNER_MANAGER / PARTNER_STAFF / ADMIN / SUPER_ADMIN. Detection роли — через
`GET /api/v1/me` сразу после логина.

### 14.1 Identity & Shell detection

```
GET /api/v1/me                              → агрегированный профиль для определения shell
POST /api/v1/me/switch-context              → переключение контекста при наличии нескольких ролей
GET /api/v1/me/notifications                → unified in-app inbox (по всем контекстам)
PATCH /api/v1/me/notifications/{id}/read    → пометка прочитанным
GET /api/v1/me/sessions                     → мои активные сессии (devices)
DELETE /api/v1/me/sessions/{id}             → logout с конкретного устройства
POST /api/v1/me/logout-all-devices          → kill switch (потеря устройства)
GET /api/v1/me/feature-flags                → активные feature flags для пользователя
GET /api/v1/me/data-export                  → GDPR data export (JSON)
DELETE /api/v1/me                           → GDPR soft delete + 30-day anonymization
```

`GET /api/v1/me` response (упрощённо):

```json
{
  "userId": "uuid",
  "foodsaveId": "FS-KZ-000001",
  "phone": "+7700...", "email": "...", "fullName": "...", "avatarUrl": "...",
  "locale": "ru",
  "primaryContext": "PARTNER",
  "availableContexts": ["CUSTOMER","PARTNER"],
  "roles": ["PARTNER_OWNER","CUSTOMER"],
  "partner": { "id":"...", "name":"...", "status":"ACTIVE", "staffRole":"OWNER" },
  "capabilities": {
    "canManageStaff": true, "canEditMenu": true, "canViewFinances": true,
    "canRequestPayout": true, "canEditPayoutAccount": true,
    "canApprovePartners": false, "canApprovePayouts": false,
    "canEditGlobalCommission": false
  },
  "unreadNotifications": 5,
  "loyaltyScore": 120, "loyaltyLevel": "ECO_HERO",
  "minAppVersion": "1.0.0"
}
```

### 14.2 Partner staff management (must-have для OWNER-shell)

```
POST   /api/v1/partners/me/staff/invite              — OWNER: создать приглашение {email, role}
POST   /api/v1/staff/invitations/{token}/accept      — (no auth) принять приглашение
GET    /api/v1/partners/me/staff                     — OWNER/MANAGER: список сотрудников
PATCH  /api/v1/partners/me/staff/{id}                — OWNER: сменить роль
DELETE /api/v1/partners/me/staff/{id}                — OWNER: soft deactivate
```

Таблица `partners.partner_invitations`:
```
id UUID, partner_id UUID, email VARCHAR(255), role VARCHAR(32),
token VARCHAR(64) UNIQUE, status VARCHAR(16) DEFAULT 'PENDING',
expires_at TIMESTAMPTZ (TTL 72ч), created_by UUID, created_at TIMESTAMPTZ,
accepted_at TIMESTAMPTZ
```

### 14.3 Dashboards (must-have для home screens)

```
GET /api/v1/partners/me/dashboard           — owner/manager: today metrics + balance widget
GET /api/v1/admin/dashboard                 — admin: KPI + pending queue + security
GET /api/v1/admin/inbox                     — admin: feed уведомлений с quick actions
POST /api/v1/admin/inbox/{id}/action        — quick approve/reject (Idempotency-Key)
GET /api/v1/admin/audit-log                 — search WHO/WHAT/WHEN
GET /api/v1/admin/sessions                  — SUPER_ADMIN: все админ-сессии
POST /api/v1/admin/users/{id}/revoke-all-sessions  — kill switch для admin
GET /api/v1/admin/security-events           — failed logins, fraud signals
```

### 14.4 Notifications routing per app context

Расширение таблицы `notifications.user_devices`:
```sql
ALTER TABLE notifications.user_devices
    ADD COLUMN app_context VARCHAR(16) NOT NULL DEFAULT 'CUSTOMER';
-- values: CUSTOMER | PARTNER_PRO | ADMIN
```

Расширение `users.notification_preferences`:
```sql
-- одна строка на (user_id, context); юзер с двумя ролями имеет две независимые настройки
ALTER TABLE users.notification_preferences DROP CONSTRAINT notification_preferences_pkey;
ALTER TABLE users.notification_preferences ADD COLUMN context VARCHAR(16) NOT NULL DEFAULT 'CUSTOMER';
ALTER TABLE users.notification_preferences ADD PRIMARY KEY (user_id, context);
```

Push routing logic (notification-service):
- При SendNotification с template `ORDER_CREATED_PARTNER_STAFF` → fetch active devices
  с `app_context = 'PARTNER_PRO'` для всех staff'ов партнёра
- При template `ORDER_CREATED_CUSTOMER` → fetch только `app_context = 'CUSTOMER'`
- Email digest (опционально, для OWNER) — раз в час сводка вместо 50 пушей

### 14.5 RBAC capabilities matrix

| capability | OWNER | MANAGER | STAFF | ADMIN | SUPER_ADMIN |
|---|---|---|---|---|---|
| canManageStaff | ✅ | ❌ | ❌ | ❌ | ❌ |
| canEditMenu / canEditBoxes | ✅ | ✅ | ❌ | ❌ | ❌ |
| canViewFinances / canRequestPayout / canEditPayoutAccount | ✅ | ❌ | ❌ | ❌ | ❌ |
| canValidateOrderCode | ✅ | ✅ | ✅ | ❌ | ❌ |
| canApprovePartners | ❌ | ❌ | ❌ | ✅ | ✅ |
| canApprovePayouts (≤500k) | ❌ | ❌ | ❌ | ✅ | ✅ |
| canApprovePayouts (>500k) | ❌ | ❌ | ❌ | ❌ | ✅ (step-up) |
| canEditGlobalCommission | ❌ | ❌ | ❌ | ❌ | ✅ (step-up) |
| canViewAuditLog | own | own | ❌ | view | full |

`capabilities` объект возвращается в `/me`, фронт скрывает кнопки по capabilities.
**Backend всё равно валидирует** (`@PreAuthorize`) — defence in depth.

---

## 15. ДОПОЛНИТЕЛЬНЫЕ UX-ЭНДПОИНТЫ ДЛЯ МОБИЛЬНЫХ ПРИЛОЖЕНИЙ

> Группа точечных endpoint'ов под конкретные экраны Customer App / FoodSave Pro.

### 15.1 Глобальный каталог категорий заведений (partner-service)

Единый платформенный справочник cuisine-категорий (BAKERY, RESTAURANT, GROCERY,
COFFEE, SUSHI, …). Партнёр выбирает одну/несколько при онбординге, покупатель
фильтрует ленту боксов по этим категориям, маркетинг видит таксономию по городу.

```
GET    /api/v1/catalog/categories                                      → 200 [Category]   // публичный, кэш CDN
GET    /api/v1/catalog/categories/{slug}                               → 200 Category
POST   /api/v1/admin/catalog/categories  { slug, nameRu, nameKz, nameEn, iconUrl, sortOrder, parentSlug? }  → 201
PATCH  /api/v1/admin/catalog/categories/{slug}  { nameRu?, ..., hidden? }    → 200
DELETE /api/v1/admin/catalog/categories/{slug}                          → 204             // мягкое: hidden=true если есть привязки
```

```json
Category {
  "slug": "bakery",
  "name": { "ru": "Пекарни", "kz": "Наубайхана", "en": "Bakeries" },
  "iconUrl": "https://cdn.foodsave.kz/cat/bakery.svg",
  "parentSlug": null,
  "sortOrder": 10,
  "hidden": false,
  "partnersCount": 47       // материализованный счётчик для UI badge
}
```

- **Auth:** publish — все, write — `ADMIN`/`SUPER_ADMIN`.
- **Schema:** `partners.cuisine_categories(slug PK, ...)` + `partners.partner_categories(partner_id, slug)` M:N.
- **Привязка к боксам:** через partner (бокс наследует категории своего заведения).
  Фильтр в `GET /api/v1/boxes/nearby?categories=bakery,coffee` (см. 15.9).
- **i18n:** имена хранятся колонками `name_ru/kz/en`, отдаются объектом `name`.
- **Cache:** Redis `catalog:categories:v{N}` 1 час, инвалидация bump-версии при admin-write.
- **Меню-категории партнёра** (внутри его меню) — это отдельная сущность
  `menu_categories` в menu-service, она автоматически создаётся через
  `PosCategorySyncedEvent` от Poster/Jowi/iiko; ручное управление в Phase 3+.

### 15.2 Карточка бокса (box-service) — детальный экран

Полная карточка для экрана «детали бокса»: цена, окно выдачи, состав,
картинки, бренд партнёра, рейтинг, расстояние от пользователя.

```
GET /api/v1/boxes/{id}                  → 200 BoxCard
GET /api/v1/boxes/{id}?lat=..&lon=..    → +distanceMeters, +etaMinutes
```

```json
BoxCard {
  "id": "uuid", "status": "AVAILABLE",
  "title": "Пекарня сюрприз-бокс M",
  "description": "3-5 позиций из утренней выпечки",
  "images": ["https://cdn.../a.jpg", "..."],
  "priceCents": 199000, "originalPriceCents": 450000, "discountPercent": 56,
  "quantityLeft": 4, "pickupWindowStart": "...", "pickupWindowEnd": "...",
  "partner": { "id": "...", "name": "Lavash & Co", "imageUrl": "...",
               "rating": 4.7, "addressShort": "пр. Достык 89" },
  "items": [ { "name": "круассан", "kcal": 280 } ],
  "tags": ["BAKERY","VEGETARIAN"],
  "distanceMeters": 740, "etaMinutes": 9
}
```

- **Auth:** опциональный JWT (анон-просмотр allowed; при наличии — добавляются
  `inFavorites: bool`, `recommendedForYou: bool`).
- **gRPC:** уже есть `box.GetBox`; REST-обёртка дополняет агрегацией partner brief
  (см. 15.5) и geo-расчётом (PostGIS `ST_Distance`).

### 15.3 Поделиться боксом (box-service)

Шеринг ссылки на бокс — для иконки «Share» в Customer App: deeplink в приложение
+ web-fallback с Open Graph превью.

```
GET /api/v1/boxes/{id}/share            → 200 ShareInfo
```

```json
ShareInfo {
  "shareUrl":  "https://foodsave.kz/b/9aXk2",     // короткий redirect (web→app)
  "deepLink":  "foodsave://box/<uuid>",
  "ogTitle":   "Lavash & Co — сюрприз-бокс за 1 990₸ (-56%)",
  "ogDescription": "Самовывоз сегодня 19:00–21:30",
  "ogImageUrl": "https://cdn.foodsave.kz/og/box/<uuid>.jpg"
}
```

- `shareUrl` обслуживается web-редиректом (`/b/{slug}`): на iOS/Android отдаёт
  Universal Link / App Link в FoodSave Pro Customer; на desktop — landing с OG.
- `og:image` рендерится `file-service` асинхронно при первой просьбе, далее
  закэшировано (TTL 24ч).

### 15.4 Logout и смена пароля (auth-service)

```
POST /api/v1/auth/logout                { refreshToken }                  → 204
POST /api/v1/auth/logout/all                                              → 204  (step-up)
POST /api/v1/me/password                { currentPassword, newPassword }  → 204
```

- **`logout`** — отзыв конкретной refresh-сессии через Keycloak
  `POST /protocol/openid-connect/logout`. Уже реализовано в `KeycloakTokenService.logout()`.
- **`logout/all`** — отозвать **все** сессии пользователя (Keycloak
  `POST /admin/realms/{realm}/users/{id}/logout`), используется при «выйти со всех
  устройств» и после смены пароля. Требует **step-up** (`X-Step-Up` HMAC-токен).
- **`/me/password`** — смена пароля через Keycloak Admin
  `PUT /users/{id}/reset-password` после валидации `currentPassword` через
  password-grant. Политика паролей — Keycloak realm setting (длина 8+, 1 цифра,
  1 заглавная). После смены — автоматически инициируем `logout/all` (silent).
- **Notes:** для OTP-юзеров (без пароля) `/me/password` возвращает
  `409 NO_PASSWORD_FLOW` — у них «забыл пароль» = OTP-вход заново.

### 15.5 Brief партнёра (partner-service) — image + name

Лёгкий endpoint для карточек в ленте, списках заказов, истории — без полного
профиля, только то, что нужно для аватарки + подписи.

```
GET  /api/v1/partners/{id}/brief                  → 200 PartnerBrief
POST /api/v1/partners/brief                       { ids: [uuid, ...] } → 200 [PartnerBrief]   // bulk
```

```json
PartnerBrief {
  "id": "uuid",
  "name": "Lavash & Co",
  "imageUrl": "https://cdn.foodsave.kz/p/<id>/logo.jpg",
  "rating": 4.7,
  "addressShort": "пр. Достык 89",
  "cuisine": "BAKERY"
}
```

- **Bulk** нужен, чтобы Customer App одним вызовом подтянул всех партнёров
  для списка боксов (избегаем N+1).
- **Cache:** Redis `partner:brief:{id}` TTL 5 мин; invalidate по
  `partner.updated` event.
- **gRPC аналог:** `partner.GetPartnerBrief` для внутренних агрегаций
  (order-service показывает партнёра в истории).

### 15.6 Экран профиля Customer App (user-service + notification-service)

Экран «Профиль» содержит: персональная информация, способ оплаты, язык, политика
конфиденциальности, параметры, переключатели Push и Рекламных уведомлений,
справочный центр, выход.

```
GET   /api/v1/me                                                       → 200 MeShell        // существует
PATCH /api/v1/me/personal       { firstName?, lastName?, email?, birthDate? }      → 200
PATCH /api/v1/me/locale         { locale: "ru"|"kz"|"en" }             → 200            // меняет JWT claim после refresh
GET   /api/v1/me/payment-methods                                       → 200 [SavedCard]    // payment-service /me/cards
POST  /api/v1/me/payment-methods/{cardId}/default                      → 204
GET   /api/v1/me/notification-preferences                              → 200 NotificationPrefs
PATCH /api/v1/me/notification-preferences { push?: bool, marketing?: bool, email?: bool, sms?: bool } → 200
GET   /api/v1/legal/privacy-policy?locale=ru                           → 200 { html, version, updatedAt }
GET   /api/v1/support/help-center?locale=ru                            → 200 { sections: [...] }   // FAQ + контакты
POST  /api/v1/auth/logout       { refreshToken }                       → 204            // 15.4
```

```json
NotificationPrefs {
  "push":      true,         // транзакционные push (заказ принят/готов/выдан)
  "marketing": false,        // рекламные push/email (скидки, новые партнёры)
  "email":     true,         // email-уведомления (чек, выписка)
  "sms":       false         // SMS (включается только для критичных)
}
```

- **Two-flag push:** `push` = транзакционные (нельзя отключить критичные — заказ
  готов/выдан); `marketing` = опт-аут промо. По GDPR/закону «О персональных данных РК»
  marketing-flag default **false**, требует явного opt-in.
- **Storage:** `users.notification_preferences` JSONB + audit log при изменении.
- **`/me/personal` PATCH:** email требует подтверждения через OTP-link (email change flow);
  телефон менять нельзя через профиль — только через step-up + OTP заново.
- **Privacy policy:** версионируется, при bump major-version форсим re-acceptance
  при следующем login (поле `users.privacy_accepted_version`).
- **Help center:** статический контент в file-service (Markdown), отдаётся cached.

### 15.7 История заказов и сводка заказа (order-service)

Лента «Мои заказы» в Customer App, детальный экран заказа, экспорт чека.

```
GET /api/v1/orders/my?status=ACTIVE|COMPLETED|CANCELLED&page=0&size=20 → 200 Page<OrderListItem>   // существует, расширить фильтром
GET /api/v1/orders/{id}                                                → 200 OrderResponse        // существует
GET /api/v1/orders/{id}/summary                                        → 200 OrderSummary         // НОВЫЙ — детальная сводка
GET /api/v1/orders/{id}/receipt.pdf                                    → 200 application/pdf      // фискальный чек
```

```json
OrderListItem {                              // лёгкая карточка для ленты
  "id": "uuid", "status": "COMPLETED",
  "partner": { "id": "...", "name": "Lavash & Co", "imageUrl": "..." },   // PartnerBrief
  "totalAmount": 1990.00,
  "pickupWindowEnd": "2026-05-19T18:15:00Z",
  "createdAt": "...",
  "thumbnailUrl": "https://cdn..../box.jpg"
}

OrderSummary {                               // экран «Сводка заказа»
  "id": "uuid",
  "status": "COMPLETED",
  "statusHistory": [
    { "status": "PENDING",   "at": "..." },
    { "status": "CONFIRMED", "at": "..." },
    { "status": "READY",     "at": "..." },
    { "status": "COMPLETED", "at": "..." }
  ],
  "partner":   { /* PartnerBrief + addressFull + phone */ },
  "box":       { "id": "...", "title": "Сюрприз-бокс M", "imageUrl": "..." },
  "items":     [ { "name": "круассан", "qty": 2 }, { "name": "капкейк", "qty": 1 } ],
  "quantity":  1,
  "pickup":    { "windowStart": "...", "windowEnd": "...", "completedAt": "...", "code": "***" },
  "payment":   { "id": "...", "method": "CARD"|"GOOGLE_PAY"|"APPLE_PAY"|"SAVED_CARD",
                 "cardLast4": "4242", "status": "SUCCESS", "amount": 1990.00 },
  "money":     { "subtotal": 1990.00, "discount": 0.00, "loyaltyApplied": 0.00,
                 "total": 1990.00, "currency": "KZT",
                 "platformAmount": 199.00, "partnerAmount": 1791.00 },   // прозрачность для пользователя
  "co2SavedGrams": 720,                                                // impact-метрика для экрана
  "canReview":   true,
  "canReorder":  true,
  "refund":      null                                                  // или { amount, reason, at } если возврат
}
```

- **`status=ACTIVE`** — серверный enum, разворачивается в
  `(PENDING|CONFIRMED|READY)`; `COMPLETED|CANCELLED` отдельно.
- **`code` маскируется** в COMPLETED — `***`, в активных — реальный 6-знак.
- **`receipt.pdf`** генерится file-service по шаблону (HTML→PDF, кешируется
  навсегда после COMPLETED — заказ иммутабелен).
- **`canReorder`** = box ещё существует И партнёр ACTIVE → кнопка «Заказать
  ещё раз» собирает корзину с тем же box_id.
- **`co2SavedGrams`** считается analytics-service per box weight + средняя
  эмиссия category (catalog field `avg_co2_per_kg`).

### 15.8 Корзина: сумма, гость-режим, мерж после регистрации (cart-service)

Сейчас cart-service хранит корзину в Redis с TTL, ключ — `cart:{userId}`. Нужны:
расчёт суммы на сервере, гостевая корзина без login, миграция в user-cart при
регистрации/входе.

#### 15.8.1 Сумма корзины

Считаем серверно — клиент НЕ доверенный (цены/скидки/комиссии могут меняться).

```
GET /api/v1/cart                  → 200 Cart            // существует, добавить блок totals
```

```json
Cart {
  "items": [
    { "boxId": "...", "quantity": 1,
      "unitPrice": 1990.00, "originalUnitPrice": 4500.00,
      "lineTotal": 1990.00, "available": true,
      "partner": { "id": "...", "name": "Lavash & Co" } }
  ],
  "totals": {
    "subtotal":       1990.00,           // сумма lineTotal по доступным позициям
    "discount":          0.00,           // промокод/лояльность
    "loyaltyDiscount":   0.00,           // отдельный пункт для UI
    "platformFee":       0.00,           // 0 — комиссию платит партнёр
    "total":          1990.00,
    "currency":        "KZT",
    "savedVsOriginal": 2510.00           // «Вы экономите 2 510 ₸»
  },
  "blockers": [],                        // пусто = можно checkout
  "ttlSeconds": 7100
}
```

- **Recalc trigger:** каждый `add/patch/remove`, плюс `GET /cart` пере-валидирует
  через gRPC `box.GetBox` (availability + актуальная цена). Если цена поменялась —
  обновляем `unitPrice` и кладём `priceChanged: true` в item.
- **`blockers`** — список причин, почему checkout запрещён:
  `BOX_UNAVAILABLE`, `BOX_SOLD_OUT`, `PICKUP_WINDOW_PASSED`, `PARTNER_INACTIVE`.
  Фронт показывает баннер и не даёт нажать «Оформить».
- **Промокод/лояльность:** применяются через `POST /api/v1/cart/promo {code}`,
  пересчёт сразу.

#### 15.8.2 Guest-cart (без регистрации)

Добавление в корзину **без login** — фундамент конверсии. После регистрации
гостевая корзина сливается с пользовательской.

```
POST /api/v1/cart/guest/init                                     → 201 { guestCartId, token }   // создать гостевой токен
POST /api/v1/cart/items?cart=<guestToken>   { boxId, quantity }  → 200 Cart                     // тот же контракт, что и /cart/items
GET  /api/v1/cart?cart=<guestToken>                              → 200 Cart
POST /api/v1/cart/merge   { guestToken }                         → 200 Cart                     // вызывается фронтом после успешного login/register
```

- **Хранение:** Redis `cart:guest:{guestCartId}` TTL 24ч; `guestCartId` — UUID v4.
- **`token`** — короткоживущий JWT (claim `{cart:guestCartId, scope:guest_cart}`,
  TTL 24ч, секрет cart-service), чтобы клиент не таскал raw cartId.
- **Limits для гостей:** max 5 разных боксов, не более 2 партнёров (как у
  залогиненных), нельзя применить промокод (не знаем кто).
- **Merge при login/register:**
  1. фронт после успешного `/auth/otp/verify` (или `/auth/social/*`) вызывает
     `POST /cart/merge { guestToken }` с уже валидным JWT пользователя;
  2. cart-service берёт оба cart'а, объединяет (сумма quantity по совпадающему
     `boxId`, проверка лимитов), сохраняет в `cart:{userId}`;
  3. при конфликте лимитов (>5 уник. боксов / >2 партнёров) — возвращает
     `409 CART_MERGE_LIMIT` со списком, которые не влезли (фронт показывает
     диалог «оставить старые или новые»);
  4. гостевой ключ удаляется.
- **Checkout заблокирован для гостей** (`POST /cart/checkout` требует JWT
  с `role=CUSTOMER`). На фронте кнопка «Оформить» из гостевого режима ведёт на
  экран входа/регистрации → merge → checkout.

### 15.9 Поиск боксов и фильтры (box-service + geo-service)

Экран поиска (см. скриншот: текстовый поиск + кнопка «Фильтр», карточки 2×N).
«Боксы поблизости» уже есть — расширяем тем же endpoint'ом параметрами поиска
и фильтров; отдельной search-точки не плодим.

```
GET /api/v1/boxes/nearby
    ?lat=..&lon=..&radius=5000
    &q=пека                      // полнотекстовый поиск
    &categories=bakery,coffee    // глобальные slug'и (15.1)
    &priceMin=500&priceMax=3000
    &discountMin=30              // % скидки от original
    &pickupWindow=now|today|tomorrow
    &dietary=vegetarian,halal,nut_free
    &openNow=true                // pickup_window_start <= now <= pickup_window_end
    &sort=distance|price|discount|rating
    &page=0&size=20
                                                               → 200 Page<BoxListItem>
GET /api/v1/boxes/filters?lat=..&lon=..                        → 200 FilterFacets   // динамические опции + counts
```

```json
FilterFacets {
  "categories": [
    { "slug": "bakery",  "name": "Пекарни",      "count": 12 },
    { "slug": "coffee",  "name": "Кофейни",      "count":  7 }
  ],
  "priceRange":    { "min": 500, "max": 12000 },
  "discountRange": { "min":  30, "max":   75 },
  "pickupWindows": [
    { "value": "now",      "label": "Сейчас",    "count": 3 },
    { "value": "today",    "label": "Сегодня",   "count": 18 },
    { "value": "tomorrow", "label": "Завтра",    "count": 24 }
  ],
  "dietary":       [
    { "value": "vegetarian", "count": 9 },
    { "value": "halal",      "count": 22 },
    { "value": "nut_free",   "count": 5 }
  ]
}
```

- **Поиск `q`:** PostgreSQL `tsvector` на `box.title || partner.name || tags`,
  GIN-индекс, weight A=title, B=partner_name, C=tags; ранжирование
  `ts_rank_cd`. Поддерживается prefix-match: `Пека` → `Пекарни`.
- **Гео:** PostGIS `ST_DWithin(box.partner_point::geography, point, radius)` +
  `ST_Distance` в SELECT для сортировки по distance.
- **Фильтры комбинируются AND**, внутри одного фильтра — OR (categories=bakery,coffee → пекарня ИЛИ кофейня).
- **`/boxes/filters`** — динамические facets под текущую гео-точку (count
  обновляется по выборке); фронт строит «Фильтр»-шторку из ответа, не из
  захардкоженного списка.
- **`dietary`** хранится массивом тегов на `boxes.dietary_tags TEXT[]`,
  заполняется партнёром при создании бокса.
- **Performance budget:** `/boxes/nearby` с фильтрами — p95 ≤ 200ms (PostgreSQL
  + Redis-cache facets 60s); query plan ревьюится при добавлении фильтров.

---

## 15. ТЕКУЩИЙ СТАТУС РЕАЛИЗАЦИИ (Июнь 2026)

> Раздел добавлен по итогам аудита кода против нового ТЗ (Partner Panel / Admin
> Console / Customer Mobile App). Фиксирует, что РЕАЛЬНО собрано в репозитории, а
> что остаётся гэпом. Существующий код не трогаем — строим только недостающее.

### 15.1 Зрелость по сервисам

| Сервис | Собрано | Гэп по новому ТЗ |
|--------|---------|------------------|
| auth-service | OTP по email (Brevo) + verify, refresh, social (Google/Apple), step-up 2FA, logout-all | Подключение SMS-провайдера (сейчас email-канал основной) |
| user-service | `/api/v1/me` агрегатор, favorites, notification preferences, GDPR export/delete, locale, avatar | session-mgmt endpoints (заглушка), CMS-контент (privacy/help — placeholder) |
| partner-service | register, staff + invitations, cuisine catalog, dashboard (stub), admin moderation | notification settings matrix, Partner Success / Quality Score |
| box-service | CRUD, search + facets, reserve/release, schedule-поля + blackouts | **Box Templates, Box Schedule (rule engine), per-box analytics (views/clicks), change-history** |
| order-service | create (idempotent), lifecycle, QR pickup + code fallback, outbox | admin manual status override surface |
| cart-service | Redis cart, guest cart, merge, multi-partner checkout | — (готов) |
| payment-service | initiate + split, webhook, refund (gRPC `processRefund`), ledger T+3, payout flow, saved cards | reconciliation, batch payout |
| commission-service | global + per-partner override + history | **комиссия по категориям заведений** |
| loyalty-service | score + levels, promo codes, referral codes | **bonus-rules config, ручная корректировка бонусов, referral-campaign mgmt, achievements** |
| review-service | submit, moderate, rating cache, banned words | **ответ партнёра, фото в отзыве, жалоба на отзыв** |
| advertising-service | banners, stories + moderation, geo-targeting, frequency cap | banner CRUD parity, story/banner analytics |
| notification-service | device reg, templates, push (FCM), event listeners, SMS broadcast | **broadcast с audience-сегментами + scheduling + history, per-partner settings matrix** |
| analytics-service | platform + partner dashboards, heatmaps, top-boxes/partners, admin-inbox | **cohort, funnel, LTV, retention, unit-economics, forecasting, marketplace/geo BI** |
| geo-service | PostGIS nearby, geocode, geofence | **city/district management CRUD, notify-me geo-subscription** |
| file-service | MinIO upload, webp, thumbnails | — (готов) |
| **— (отсутствуют целиком)** | — | **support-service (тикеты/диспуты/refund-requests), automation-rules engine, roles/permissions matrix, fraud/risk monitoring; audit_log entity есть, adoption частичный** |

### 15.2 Новые сервисы и порты (добавляются)

| Сервис | Порт | БД Schema | gRPC Port | Контур |
|--------|------|-----------|-----------|--------|
| support-service | 8098 | support | 9098 | Support/Disputes/Refunds |
| *(roles/automation/fraud)* | 8099 | admin_platform | 9099 | Платформенный админ-контур (либо расширение analytics) |

### 15.3 Новые / расширяемые proto-контракты

```
proto/support_service.proto      (НОВЫЙ): OpenDisputeForOrder, GetTicketCountByUser, CountOpenForAdminInbox
proto/box_service.proto          (+): CreateBoxFromTemplate, schedule-run hooks
proto/analytics_service.proto    (+): GetCohort, GetFunnel, GetLtv, GetUnitEconomics
proto/loyalty_service.proto      (+): AdjustBonus, GetBonusRules
proto/commission_service.proto   (+): GetCategoryRate
proto/notification_service.proto (+): CreateBroadcast, GetBroadcastAudienceCount
proto/geo_service.proto          (+): City/District CRUD, SubscribeNotifyMe
```

---

## 16. ГЭПЫ ПО НОВОМУ ТЗ (Admin / Partner / Mobile)

Карта недостающих возможностей → сервис-владелец → экраны ТЗ. Порядок постройки
(один контур целиком, затем следующий): 1 → 2 → 3 → 4.

### Контур 1 — Support / Disputes / Refunds (новый `support-service`)
- **Экраны:** Mobile 24–25, 38; Partner Pro 29; Admin 59–62, 93 (Moderation Center).
- tickets, ticket_messages (чат + internal-note), disputes, refund_requests
  (state-machine New→UnderReview→Approved/Rejected→Refunded/Closed, SLA, evidence-фото через file-service).
- Решение по refund → gRPC `payment.processRefund` + ledger `REFUND_DEBIT` + возврат бонусов (loyalty event).
- События `dispute.opened` / `refund.requested` уже потребляются `analytics AdminInboxListener` — переиспользуем routing keys.

### Контур 2 — Box Templates + Schedule (расширение `box-service`)
- **Экраны:** Partner Pro 14–15 (templates), 20–24 (schedule + history + per-box analytics).
- box_templates, box_schedule_rules (cadence daily / weekdays-mask / interval-N), box_schedule_runs (история).
- `@Scheduled` reconciler (паттерн advertising-service) → существующий box-create путь.
- per-box view/click счётчики + change-history (цена/кол-во/статус).

### Контур 3 — Admin BI Analytics (расширение `analytics-service`)
- **Экраны:** Admin 94–116 (Executive, Product, Retention, Cohort, Funnel, LTV, Unit Economics, Marketplace, Geo, Promo/Referral/Notification/Story analytics, Forecasting).
- cohort_retention, funnel_steps, user_ltv, unit_economics_daily + scheduled rollup jobs (сейчас отсутствуют).
- partner-facing box-comparison (экран 21).

### Контур 4 — Automation + Roles + Fraud (новый платформенный сервис)
- **Экраны:** Admin 124–126 (Automation Rules), 127–128 (Admin Users / Roles & Permissions), 115 + 122–123 (Fraud / Risk / Sessions).
- admin_roles + role_permissions matrix + admin_users; automation_rules + executions; fraud_signals + scores + device_links.
- audit_log adoption: запись на каждую admin-мутацию во всех сервисах (cross-cutting в shared-security).

---

## 17. РЕАЛИЗОВАНО В ИТЕРАЦИИ (Июнь 2026, build не верифицирован — env offline)

> Код написан по конвенциям сервисов-образцов; компиляция/тесты не прогнаны
> (Gradle-кэш без grpc-netty-shaded + byte-buddy). Все правки аддитивные.

**4 контура:**
- ✅ support-service (8098/9098): tickets, disputes, refund_requests (state-machine + SLA + evidence), REST customer/partner/admin, gRPC, события `dispute.opened`/`refund.requested`/`refund.approved`.
- ✅ box-service: box_templates, box_schedule_rules (DAILY/WEEKDAYS/INTERVAL + `computeNextRun`), box_schedule_runs, reconciler (REQUIRES_NEW isolation), box_change_history (hook в edit-пути), box_metrics (views/clicks).
- ✅ analytics-service: cohort/funnel/LTV/retention/unit-economics (Контур 3) + forecasting (moving-average) + marketplace sell-through + Partner Quality Score (Partner Success).
- ✅ admin-platform/analytics: roles/permissions matrix, automation rules engine, fraud monitoring, audit (Контур 4).

**Догнаны gaps:**
- ✅ payment: consumer `refund.approved` → `processRefund` + ledger `REFUND_DEBIT`.
- ✅ commission: ставки по категориям заведений (CRUD + history).
- ✅ loyalty: bonus_rules config, ручная корректировка (adjust), referral campaigns, achievements (milestones), bonus-return при refund.
- ✅ notification: broadcast (audience + scheduling + history + dispatcher) + per-partner settings matrix.
- ✅ review: ответ партнёра, жалоба на отзыв (review_reports), фото отзыва.
- ✅ geo: cities/districts CRUD + service-pause, notify-me гео-подписки.
- ✅ advertising: banner/campaign analytics endpoint.

**Инфраструктура:**
- ✅ file-service: поддержка Yandex Object Storage (S3-совместимое) — profile `yandex`
  (`application-yandex.yml`): endpoint `storage.yandexcloud.net`, region `ru-central1`,
  ключи через env (`YC_S3_ACCESS_KEY/SECRET_KEY`), `auto-create-buckets=false`,
  `bucket-prefix` (имена бакетов у Yandex глобально уникальны). MinIO local — дефолт без profile.

## 18. ПОЛНОЕ ПОКРЫТИЕ ТЗ — ФАЗЫ A–G (Июнь 2026, build не верифицирован)

- **A** Infra: `shared-export` (CSV+PDF/OpenPDF), RBAC (`@RequiresPermission`+aspect+`/admin/me/permissions`), `shared-realtime` (STOMP WS), audit (`@Audited`→единый PlatformAudit), client-events ingestion (`POST /api/v1/events` + partitioned `client_events`).
- **B** Finance: reconciliation (import/auto-match/manual-link/resolve), bulk-payout, manual-correction (ledger ADJUSTMENT), statements CSV/PDF, finance-summary + partner-financials BI.
- **C** Admin ops: moderation queue (единая, dispute-listener), integration center, Live Ops (WS bridge), CRM tags/notes, categories full (3 вида + on-home + reorder), geo gap-analysis. Sessions — уже были.
- **D** Analytics: product (DAU/WAU/MAU/sticky), funnel (client_events), attribution (by source). Retention/cohort — уже были. Promo/referral/notification/story-banner BI — данные в сервисах-владельцах (сводный ETL — отдельный заход).
- **E** Partner: availability/service-hours (toggle+hours+holidays+temp-close+event). Finance dashboard / tx / payout-history / POS connect+sync-history / partner dashboard agg — **уже были собраны ранее**.
- **F** POS Jowi + iiko адаптеры — **уже были собраны ранее** (+ SyncRun history).
- **G** auth SMS (Mobizon) + stories/banner feed — **уже были**; CMS-контент + impact/leaderboard — собраны.

**Остаточные пункты (после A–G):**
- Сводный BI-ETL по promo/referral/notification/story-banner в analytics — данные уже есть в сервисах-владельцах (loyalty promo, advertising story/banner counters, notification delivery_log); единый сводный экран — отдельный заход без дублирования.
- Operational SLA-аналитика (screen 114) — таймстампы есть в support/admin-platform; сводная агрегация — follow-up.
- @Audited/@RequiresPermission rollout — механизм готов (aspect+safe default); проставить аннотации на все admin-мутации по сервисам — инкрементально.
- Box-visibility honoring `partner.availability.changed` — событие публикуется; потребитель в box-service — follow-up.
- Полный Keycloak Admin API для session block-device — базовый session list/revoke есть.
