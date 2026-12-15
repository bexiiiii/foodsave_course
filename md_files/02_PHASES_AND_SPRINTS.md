# FoodSave.kz — Backend Master Prompt
## Файл 2: Фазы, Спринты и Имплементация

> **Область применения:** Backend только (Java 21 + Spring Boot 3)
> **Стек:** Java 21 / Spring Boot 3 / PostgreSQL 16 / RabbitMQ / gRPC / Keycloak / K8s
> **Старт:** Май 2026

---

## ОБЩИЙ ТАЙМЛАЙН BACKEND

```
Месяц 1 (Май):     Инфраструктура + FOODSAVE ID (Keycloak) + Core Services
Месяц 2 (Июнь):    Бизнес-логика (Меню, Боксы, Заказы, Оплата, Реклама v1)
Месяц 3 (Июль):    Финализация + Реклама полная + QA + Нагрузочное + Security Audit
Буфер (Авг нед 1-2): Production Deploy
```

---

## ФАЗА 1 — ИНФРАСТРУКТУРА И ФУНДАМЕНТ (Май, Недели 1–4)

### Спринт 1.1 (Нед 1–2): Инфраструктура

**Цель:** Локальная среда работает, все сервисы стартуют, CI настроен.

#### Задачи:

**1.1.1 Docker Compose (локальная разработка)**

```yaml
# docker-compose.yml — все зависимости одной командой
services:
  postgres:
    image: postgis/postgis:16-3.4
    environment:
      POSTGRES_PASSWORD: foodsave_dev
      POSTGRES_USER: foodsave
    ports: ["5432:5432"]
    
  redis:
    image: redis:7-alpine
    ports: ["6379:6379"]
    
  rabbitmq:
    image: rabbitmq:3.13-management
    ports: ["5672:5672", "15672:15672"]      # 15672 — management UI
    environment:
      RABBITMQ_DEFAULT_USER: foodsave
      RABBITMQ_DEFAULT_PASS: foodsave_dev
      
  keycloak:
    image: quay.io/keycloak/keycloak:24.0
    command: start-dev --import-realm
    environment:
      KEYCLOAK_ADMIN: admin
      KEYCLOAK_ADMIN_PASSWORD: admin_dev
    volumes:
      - ./keycloak/realm-export.json:/opt/keycloak/data/import/realm.json
    ports: ["8180:8080"]

  config-server:
    build: ./config-server
    ports: ["8888:8888"]
    environment:
      SPRING_PROFILES_ACTIVE: native
      SPRING_CLOUD_CONFIG_SERVER_NATIVE_SEARCH_LOCATIONS: file:/config
    volumes:
      - ./config-server/config:/config

  vault:
    image: hashicorp/vault:1.17
    cap_add:
      - IPC_LOCK
    ports: ["8200:8200"]
    environment:
      VAULT_DEV_ROOT_TOKEN_ID: root-dev-token
      VAULT_DEV_LISTEN_ADDRESS: 0.0.0.0:8200
    
  minio:
    image: minio/minio:latest
    command: server /data --console-address ":9001"
    ports: ["9000:9000", "9001:9001"]
    
  jaeger:
    image: jaegertracing/all-in-one:latest
    ports: ["16686:16686", "4317:4317"]     # 16686 — Jaeger UI
```

**1.1.2 Keycloak Realm Setup**

```
Действия:
□ Создать realm: foodsave
□ Создать роли: CUSTOMER, PARTNER, PARTNER_STAFF, ADMIN, SUPER_ADMIN
□ Создать клиентов: foodsave-mobile (PKCE), foodsave-web, foodsave-backend
□ Настроить Identity Providers: Google, Apple
□ Настроить SMS OTP через Keycloak SPI (Mobizon)
□ Создать Spring Cloud Config Server и вынести туда общие application.yml по профилям
□ Поднять HashiCorp Vault для production-grade secrets вместо plain K8s Secrets
□ Описать Terraform как IaC для cloud infra (VPC, DB, broker, ingress, storage)
□ Экспортировать realm-export.json в /keycloak/ репозитория
□ Настроить custom mapper для foodsave_id claim
□ Добавить MFA policy для ролей ADMIN, SUPER_ADMIN
```

**1.1.3 GitHub Actions CI Pipeline**

```yaml
# .github/workflows/ci.yml
name: FoodSave Backend CI
on: [push, pull_request]
jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with: { java-version: '21', distribution: 'temurin' }
      - name: Build & Test
        run: ./gradlew clean build test
      - name: OWASP Dependency Check
        run: ./gradlew dependencyCheckAnalyze
      - name: Docker Build
        run: docker build -t foodsave/${{ matrix.service }}:${{ github.sha }} .
      - name: Push to Registry
        run: docker push foodsave/${{ matrix.service }}:${{ github.sha }}
```

**1.1.4 Мультимодульный Gradle проект**

```
foodsave-backend/
├── build.gradle (root)
├── settings.gradle
├── proto/                       # .proto файлы ВСЕХ сервисов
│   ├── user_service.proto
│   ├── partner_service.proto
│   ├── order_service.proto
│   ├── ...
│   └── advertising_service.proto
├── shared/
│   ├── shared-domain/           # Общие Value Objects, Events
│   ├── shared-security/         # Keycloak config, SecurityUtils
│   ├── shared-grpc/             # gRPC interceptors, stubs
│   └── shared-messaging/        # RabbitMQ config, base events
├── services/
│   ├── api-gateway/
│   ├── auth-service/
│   ├── user-service/
│   ├── partner-service/
│   ├── menu-service/
│   ├── pos-integration-service/
│   ├── box-service/
│   ├── order-service/
│   ├── payment-service/
│   ├── notification-service/
│   ├── geo-service/
│   ├── review-service/
│   ├── loyalty-service/
│   ├── analytics-service/
│   ├── commission-service/
│   ├── file-service/
│   └── advertising-service/
└── k8s/
    ├── base/
    └── overlays/
        ├── dev/
        ├── staging/
        └── prod/
```

**1.1.5 PostgreSQL схемы (Liquibase — каждый сервис)**

```
□ Создать отдельные БД schemas: users, partners, menu, boxes, orders,
  payments, notifications, geo, reviews, loyalty, analytics, commissions,
  files, advertising
□ Настроить connection pools (HikariCP) per service
□ Первичные миграции для каждого сервиса
□ Настроить Read Replica для analytics-service
```

**Definition of Done Спринт 1.1:**
- [ ] `docker-compose up` стартует ВСЕ зависимости без ошибок
- [ ] Keycloak доступен на :8180, realm настроен, экспортирован
- [ ] Spring Cloud Config Server доступен на :8888 и обслуживает local/dev/staging/prod profiles
- [ ] HashiCorp Vault доступен и используется для secrets в dev/staging/prod
- [ ] Terraform план описывает всю cloud infra без ручной настройки
- [ ] GitHub Actions CI проходит на main ветке
- [ ] Все Gradle модули компилируются
- [ ] RabbitMQ Management UI показывает exchanges/queues
- [ ] Jaeger UI доступен для трейсинга

---

### Спринт 1.2 (Нед 3–4): Auth + Core Services

**Цель:** FOODSAVE ID работает, базовые CRUD сервисы готовы.

#### auth-service

```
Роль: Тонкий прокси над Keycloak + кастомная логика
  
REST Endpoints (внешние через API Gateway):
  POST /api/v1/auth/otp/send          — инициировать SMS OTP (rate limit: 3/5min)
  POST /api/v1/auth/otp/verify         — верифицировать OTP → redirect to Keycloak
  POST /api/v1/auth/token/refresh      — refresh token (делегируется Keycloak)
  POST /api/v1/auth/logout             — logout (revoke tokens в Keycloak)
  
gRPC (внутренние):
  ValidateToken(token) → TokenValidationResponse
  GetUserRoles(userId) → RolesResponse

Keycloak SPI (кастомный Java провайдер):
  PhoneOtpAuthenticator — обрабатывает SMS OTP flow в Keycloak
  MobizonSmsProvider — отправка SMS через Mobizon API

Важно: Access Token 15 минут, Refresh 30 дней, OTP TTL 5 минут
Rate Limit OTP: 3 попытки/5 минут/номер телефона (Redis counter)
```

#### user-service

```
REST (внешние):
  GET    /api/v1/users/me              — текущий профиль (по JWT)
  PUT    /api/v1/users/me              — обновить профиль
  DELETE /api/v1/users/me              — GDPR удаление (soft delete + Keycloak)
  POST   /api/v1/users/me/avatar       — загрузить аватар
  GET    /api/v1/users/me/foodsave-id  — получить FOODSAVE ID
  GET    /api/v1/users/me/favorites     — избранные заведения и боксы
  POST   /api/v1/users/me/favorites     — добавить в избранное
  DELETE /api/v1/users/me/favorites/{id} — удалить из избранного
  GET    /api/v1/users/me/orders       — история заказов с фильтрами status/from/to/partnerId
  GET    /api/v1/users/me/impact       — спасённая еда, экономия, заказы, динамика
  GET    /api/v1/users/me/notification-preferences
  PUT    /api/v1/users/me/notification-preferences

gRPC (внутренние):
  GetUser(userId) → UserResponse
  GetUsersByIds([ids]) → UsersResponse
  UpdateUserLocale(userId, locale) → UserResponse

Логика FOODSAVE ID:
  При создании пользователя → генерировать FS-KZ-NNNNNN (sequence в PostgreSQL)
  Хранить в users таблице + синхронизировать в Keycloak custom attribute
```

#### partner-service

```
REST (внешние):
  POST   /api/v1/partners/register     — регистрация заведения (PARTNER роль)
  GET    /api/v1/partners/{id}         — публичный профиль
  PUT    /api/v1/partners/me           — обновить профиль партнёра
  GET    /api/v1/partners/me/status    — статус модерации
  POST   /api/v1/partners/me/documents  — загрузка документов онбординга
  GET    /api/v1/partners/me/documents   — список документов и статусов
  POST   /api/v1/partners/me/staff/invite — пригласить сотрудника
  PATCH  /api/v1/partners/me/staff/{id}/roles — управлять правами staff
  
  # Admin endpoints
  GET    /api/v1/admin/partners        — список всех (ADMIN)
  PUT    /api/v1/admin/partners/{id}/approve   — одобрить (ADMIN)
  PUT    /api/v1/admin/partners/{id}/reject    — отклонить (ADMIN)
  PUT    /api/v1/admin/partners/{id}/suspend   — заблокировать (ADMIN)

gRPC (внутренние):
  GetPartner(id) → PartnerResponse
  GetPartnersByCity(cityId) → PartnersResponse
  UpdatePartnerStatus(id, status) → PartnerResponse
  GetPartnerCommissionRate(id) → CommissionRateResponse

Модерация workflow:
  PENDING → (Admin approve) → ACTIVE
  PENDING → (Admin reject) → REJECTED
  ACTIVE → (Admin suspend) → SUSPENDED
  RabbitMQ event: partner.approved → notification-service
  Documents flow: partner.registered → waiting for docs → admin review → approve/reject
```

#### file-service

```
REST (внешние):
  POST   /api/v1/files/upload          — загрузить файл (multipart)
  GET    /api/v1/files/{id}            — получить URL
  DELETE /api/v1/files/{id}            — удалить (только владелец)

Логика:
  Принять файл → валидировать (тип, размер) → конвертировать в WebP (Thumbnailator)
  → сохранить в MinIO → вернуть CDN URL
  
Ограничения:
  Макс размер: 10MB на файл
  Форматы: JPG, PNG, WEBP
  Конвертация: все → WebP + генерация thumbnail 400x400
  
MinIO buckets: partner-images, box-images, user-avatars, ad-banners
```

**Definition of Done Спринт 1.2:**
- [ ] Полный auth flow: OTP → Keycloak JWT → валидация в сервисе
- [ ] Google Sign-In через Keycloak Identity Provider работает
- [ ] FOODSAVE ID генерируется и присутствует в JWT
- [ ] Swagger UI показывает все эндпоинты auth/user/partner/file
- [ ] gRPC коммуникация между сервисами работает (unit + integration тесты)
- [ ] Admin может одобрять партнёров через API
- [ ] Файлы загружаются в MinIO и конвертируются в WebP

---


## ФАЗА 2 — БИЗНЕС-ЛОГИКА (Июнь, Недели 5–8)

### Спринт 2.1 (Нед 5–6): Меню + Боксы + POS + Гео

#### menu-service

```
REST (внешние — для партнёра):
  GET    /api/v1/menu/items             — список позиций меню партнёра
  POST   /api/v1/menu/items             — добавить позицию
  PUT    /api/v1/menu/items/{id}        — редактировать
  DELETE /api/v1/menu/items/{id}        — архивировать (soft delete)
  POST   /api/v1/menu/import/csv        — импорт из CSV
  POST   /api/v1/menu/import/excel      — импорт из Excel (Apache POI)
  POST   /api/v1/menu/pos/sync          — триггер синхронизации с POS

gRPC (внутренние):
  GetMenuItems(partnerId) → MenuItemsResponse
  GetLowStockItems(partnerId) → MenuItemsResponse   — для box-service
  GetMenuItem(itemId) → MenuItemResponse

POS синхронизация (через pos-integration-service):
  Scheduled: каждые 30 минут → fetchMenu() → update/insert menu_items
  Webhook триггер: партнёр нажал "синхронизировать" → немедленная синхронизация
  Конфликт-резолюция: POS данные имеют приоритет для цены и остатков
```

#### pos-integration-service

```
Внутренний сервис (нет внешних REST)

gRPC:
  SyncMenu(partnerId) → SyncResult
  TestConnection(credentials) → ConnectionStatus
  GetAdapterTypes() → AdapterTypesResponse

Poster REST API интеграция:
  Base URL: https://joinposter.com/api/
  Endpoint: /menu.getProducts — получить все позиции меню
  Endpoint: /menu.getIngredients — остатки
  Auth: API key (хранится зашифровано в partners.pos_credentials JSONB)
  
Retry логика: 3 попытки с exponential backoff (1s, 5s, 30s)
Circuit Breaker: если Poster недоступен 5 минут → suspend sync, alert
```

#### box-service

```
REST (внешние):
  # Партнёрские
  POST   /api/v1/boxes                  — создать бокс
  PUT    /api/v1/boxes/{id}             — редактировать
  DELETE /api/v1/boxes/{id}             — удалить (если нет активных заказов)
  PATCH  /api/v1/boxes/{id}/quantity    — изменить остаток
  POST   /api/v1/boxes/{id}/hide        — скрыть бокс (временно)
  PATCH  /api/v1/boxes/{id}/schedule    — задать available_days / pickup_from / pickup_to
  POST   /api/v1/boxes/{id}/blackouts   — добавить blackout period
  
  # Публичные (для мобильного)
  GET    /api/v1/boxes?lat=&lng=&radius=&categoryId=&tags=&priceMin=&priceMax=&pickupFrom=&pickupTo=&ratingMin= — боксы рядом + фильтры
  GET    /api/v1/boxes/{id}             — детали бокса
  GET    /api/v1/partners/{id}/boxes    — боксы заведения

gRPC (внутренние):
  GetBox(id) → BoxResponse
  ReserveBox(boxId, orderId, quantity, idempotencyKey) → ReserveBoxResponse  — атомарно и идемпотентно
  ReleaseBox(boxId, orderId, quantity) → Empty               — при отмене заказа
  GetBoxesByPartner(partnerId) → BoxesResponse

Важная логика:
  Резервация атомарная: Redisson RLock на box:{boxId} + повторная проверка stock в транзакции
  Допустимая альтернатива при отсутствии Redis lock: SELECT ... FOR UPDATE SKIP LOCKED
  Остаток = 0 → статус UNAVAILABLE автоматически
  Автоподсказки: GetLowStockItems из menu-service → подсветить при создании бокса
  Шаблоны боксов: сохранить конфигурацию для повторного использования
  Расписание бокса: available_days + pickup_from/pickup_to + blackout calendar обязательны
  
Два режима цены:
  MANUAL: партнёр вводит цену вручную
  PERCENTAGE: цена = сумма позиций * (1 - discount_percent/100)
```

#### geo-service

```
REST (внешние):
  GET /api/v1/geo/partners/nearby?lat=&lng=&radius=&city=  — ближайшие заведения
  GET /api/v1/geo/geocode?address=                          — адрес → координаты

gRPC (внутренние):
  GetNearbyPartners(lat, lng, radiusMeters, cityId) → PartnerLocationsResponse
  GeocodeAddress(address) → CoordinatesResponse
  IsInGeoFence(lat, lng, fenceId) → BoolResponse   — для advertising-service

PostGIS запрос ближайших партнёров:
  SELECT p.id, p.name, 
    ST_Distance(p.geo_point, ST_SetSRID(ST_Point(:lng, :lat), 4326)::geography) AS distance
  FROM partners p
  WHERE p.status = 'ACTIVE'
    AND p.city_id = :cityId
    AND ST_DWithin(p.geo_point, ST_SetSRID(ST_Point(:lng, :lat), 4326)::geography, :radiusMeters)
  ORDER BY distance
  LIMIT 50;

OpenStreetMap Nominatim Search API:
  Base URL: https://nominatim.openstreetmap.org/search
  Параметры: q, format=jsonv2, limit=1, countrycodes=kz
  Кэш результатов в Redis (TTL 24 часа), не более 1 запроса/сек
  MapLibre используется в web/Flutter для отрисовки карты
```

**Definition of Done Спринт 2.1:**
- [ ] Партнёр может создать меню через API (вручную + CSV импорт)
- [ ] Poster POS синхронизация работает (тест с реальным аккаунтом Poster)
- [ ] Бокс создаётся с позициями меню, остаток контролируется атомарно
- [ ] geo-service возвращает ближайших партнёров с PostGIS
- [ ] Все gRPC методы покрыты integration тестами (Testcontainers)

---

### Спринт 2.2 (Нед 7–8): Корзина + Заказы + Оплата + Уведомления

#### cart-service

```
Storage: Redis only (без PostgreSQL).
  Key: cart:{userId}
  TTL: 24 часа (sliding)

REST (внешние — Customer):
  GET    /api/v1/cart                  — моя корзина (с revalidation)
  POST   /api/v1/cart/items            — добавить { boxId, quantity }
  PATCH  /api/v1/cart/items/{boxId}    — изменить quantity
  DELETE /api/v1/cart/items/{boxId}    — удалить позицию
  DELETE /api/v1/cart                  — очистить
  POST   /api/v1/cart/checkout         — оформить заказ(ы) (Idempotency-Key обязателен)

gRPC (внутренние):
  GetCart(userId) → CartResponse        — для order-service (не обязательно в v1)
  ClearCart(userId) → Empty             — для cleanup после успешного checkout

Логика:
  0. Каждая операция проверяет JWT ownership: userId из path/body == subject JWT
  1. POST /items → gRPC box-service.GetBox():
       — если бокс не AVAILABLE → 409
       — если quantityAvailable < requested → 409
       — иначе сохранить snapshot (price, title, partnerId) в Redis
  2. Multi-partner: cart может содержать позиции от разных partner_id
  3. GET /cart всегда делает revalidation каждой позиции через gRPC box-service.
     Помечает позицию unavailable=true с reason:
       sold_out / partner_inactive / quantity_changed / pickup_window_expired
     или priceChanged=true с актуальной ценой.
  4. POST /checkout:
       — если хоть одна позиция unavailable → 409 CART_HAS_UNAVAILABLE
         (клиент должен удалить / уменьшить quantity и повторить)
       — иначе group by partnerId → для каждой группы вызывает
         gRPC order-service.CreateOrder с idempotencyKey = checkoutKey + ":" + partnerId
       — успешные orderId возвращаются клиенту; cart очищается
       — если один из CreateOrder упал — rollback: ReleaseBox для уже зарезервированных
         + cart НЕ очищается (пользователь видит, какие позиции прошли)

Rate-limit (Redis counters):
  add/patch:   60 запросов / 5 минут / user
  checkout:    3 запроса  / минута / user
  max позиций в одной корзине: 20
  max quantity per box: box.quantityAvailable
```

#### order-service

```
REST (внешние):
  POST   /api/v1/orders                 — создать заказ (Idempotency-Key обязателен)
  GET    /api/v1/orders/{id}            — детали заказа
  GET    /api/v1/orders/my              — мои заказы (покупатель, фильтры status/from/to/partnerId)
  POST   /api/v1/orders/{id}/cancel     — отменить (до времени самовывоза)
  POST   /api/v1/orders/{id}/complete   — выдать (партнёр вводит код заказа)
  GET    /api/v1/orders/{id}/code       — короткий код заказа для самовывоза (показ покупателю)
  POST   /api/v1/orders/validate-code   — проверить код (партнёр вводит вручную)
  GET    /api/v1/partners/me/orders     — заказы партнёра (с фильтрацией)
  
WebSocket (реалтайм для Partner Panel):
  /ws/partner/{partnerId}/orders        — новые заказы в реалтайм
  STOMP protocol, auth через JWT

gRPC (внутренние):
  GetOrder(id) → OrderResponse
  UpdateOrderStatus(id, status) → OrderResponse
  GetOrdersByPartner(partnerId, from, to) → OrdersResponse
  ValidateOrderCode(partnerId, code) → ValidateCodeResponse
  GetOrderStats(partnerId, period) → OrderStatsResponse  — для analytics

Создание заказа (транзакционная логика):
  0. Проверить Idempotency-Key и вернуть исходный ответ при повторе
  1. Валидировать бокс → gRPC box-service.GetBox()
  2. Проверить что партнёр ACTIVE → gRPC partner-service.GetPartner()
  3. Рассчитать комиссию → gRPC commission-service.CalculateCommission()
  4. Атомарно: создать заказ (PENDING) + резервировать бокс под distributed lock → gRPC box-service.ReserveBox()
  5. Создать payment request → gRPC payment-service
  6. Publish event: OrderCreatedEvent → RabbitMQ order.events exchange
  7. Запустить таймер подтверждения партнёром (5–10 минут), после которого заказ auto-cancel

Транзакционные гарантии:
  order-service и payment-service используют DB transaction boundary + outbox table для публикации событий
  после commit; rollback всегда отменяет reservation/payment side effects

Отмена заказа:
  Инициатор: покупатель, партнёр, либо system timeout
  Действия: release box → refund через payment gateway API → order status = CANCELLED → notification обеим сторонам
  После CANCELLED все повторные запросы должны быть идемпотентны и не создавать дублей refund/release

Код заказа (pickup code):
  Формат: 6-значный буквенно-цифровой (например, "A4F92K") — без похожих символов 0/O, 1/I/L
  Генерация: при переводе в CONFIRMED, уникален в рамках партнёра + активного окна (UNIQUE constraint partner_id + code WHERE status IN (CONFIRMED, READY))
  Хранение: order_code в таблице orders (хэш + plaintext в течение pickup window; после COMPLETED — только хэш)
  TTL: действует до pickup_window_end + 15 минут
  Передача покупателю: показывается в мобильном приложении после оплаты + дублируется в push/email
  Валидация: партнёр вводит код в Partner Panel → POST /orders/validate-code
    - проверка: code совпадает + order.partner_id = current партнёр + статус CONFIRMED/READY + не истёк
    - rate-limit: 5 неверных попыток за 5 минут на партнёра → блокировка ввода на 15 минут
  После успешной валидации: статус → COMPLETED

Статусы заказа:
  PENDING → (оплата) → CONFIRMED → (готов) → READY → (ввод кода) → COMPLETED
  PENDING/CONFIRMED → (отмена) → CANCELLED

Нотификация партнёра:
  При новом заказе событие уходит в notification-service, дальше:
    - WebSocket/STOMP в Partner Panel
    - push для мобильного партнёрского клиента
    - SMS fallback если не удалось доставить онлайн
    - browser sound cue для панели
  Если партнёр не подтвердил заказ вовремя, order-service делает auto-cancel и refund
```

#### payment-service

```
REST (внешние):
  POST   /api/v1/payments/initiate           — инициировать оплату (Idempotency-Key обязателен)
  POST   /api/v1/payments/webhook            — webhook от платёжного шлюза (idempotent by payment_external_id + status)
  GET    /api/v1/payments/{id}               — статус оплаты
  POST   /api/v1/payments/{id}/refund        — возврат (полный/частичный)

  # Партнёр — баланс и выводы
  GET    /api/v1/payments/partners/me/balance       — текущий баланс к выплате
  GET    /api/v1/payments/partners/me/ledger        — история начислений/списаний
  POST   /api/v1/payments/partners/me/payouts       — запросить вывод средств
  GET    /api/v1/payments/partners/me/payouts       — список своих выводов

  # Admin — модерация и обработка выводов
  GET    /api/v1/admin/payouts?status=PENDING       — все запросы на выплату
  POST   /api/v1/admin/payouts/{id}/approve         — одобрить (отправить в банк)
  POST   /api/v1/admin/payouts/{id}/reject  {reason}— отклонить
  POST   /api/v1/admin/payouts/{id}/mark-paid       — пометить выплачено вручную
  POST   /api/v1/admin/partners/{id}/payout-account — задать/обновить реквизиты

gRPC (внутренние):
  InitiatePayment(orderId, amount) → PaymentResponse
  GetPayment(id) → PaymentResponse
  ProcessRefund(paymentId, amount) → RefundResponse
  GetPartnerBalance(partnerId) → BalanceResponse

═══════════════════════════════════════════════════════════════════
МОДЕЛЬ СПЛИТА (актуальная):
  ВСЯ сумма заказа сначала зачисляется на расчётный счёт FoodSave (мерчант шлюза).
  Платёжный шлюз (PayBox.kz / CloudPayments) — единый получатель платежа.
  Распределение НЕ выполняется шлюзом, а ведётся внутренним ledger:
    1. Списание с покупателя: total_amount = box.price × quantity (минус промокод)
    2. Логическое разделение в нашей БД:
         platform_amount = total_amount × commission_rate / 100   (наш доход)
         partner_amount  = total_amount − platform_amount         (долг партнёру)
    3. partner_amount записывается в partner_ledger как CREDIT (увеличивает баланс к выплате)
    4. При refund — обратная запись DEBIT в partner_ledger
    5. При completed заказе → событие PARTNER_BALANCE_UPDATED для analytics

  Зачем так: упрощает PCI-обязательства (один merchant), уменьшает FX/комиссии шлюза,
  даёт нам контроль удержаний (chargeback, hold под спор, штрафы за нарушения).
═══════════════════════════════════════════════════════════════════

ВЫВОД СРЕДСТВ ПАРТНЁРОМ (payouts):
  Реквизиты партнёра:
    partner_payout_accounts {partner_id, bank_name, iban, bin, beneficiary, currency}
    Заполняются при онбординге, валидируются через Kazpost / Halyk API (если доступно)
    Изменение реквизитов → требует повторного approval от ADMIN

  Условия запроса вывода:
    - минимальная сумма: 5 000 ₸ (конфигурируется в settings)
    - партнёр должен быть status = ACTIVE
    - не должно быть открытых disputes/chargebacks по его заказам
    - нельзя запросить если есть PENDING payout (один активный за раз)
    - период удержания: средства доступны через T+3 дня после ORDER_COMPLETED
      (защита от refund/chargeback)

  Расписание выплат:
    - вручную по запросу партнёра (моментальный запрос)
    - автоматически: 1-го и 15-го числа каждого месяца — Scheduled task
      создаёт PENDING payout на весь доступный баланс ≥ минимальной суммы

  Жизненный цикл payout:
    REQUESTED → (admin approve) → APPROVED → (банковский перевод) → PAID
    REQUESTED → (admin reject)  → REJECTED  (баланс возвращается)
    APPROVED  → (банк ошибка)   → FAILED    (баланс возвращается, alert)

  Хранение: payouts {id, partner_id, amount, status, requested_at, processed_at,
                     bank_reference, admin_id, reject_reason}

  При статусе PAID:
    - списать сумму с partner_ledger (DEBIT с типом PAYOUT)
    - publish PayoutCompletedEvent → notification (push + email + SMS партнёру)
    - сгенерировать акт сверки (PDF) → file-service

  Комиссия за вывод:
    - тариф банка (фиксированная сумма, например 250 ₸) удерживается из суммы payout
    - отображается партнёру до подтверждения запроса

Интеграция PayBox.kz / CloudPayments:
  Webhook: POST /api/v1/payments/webhook → verify signature → update status
  Хранение: НЕ хранить данные карты — только payment_id от шлюза (PCI DSS)
  Повторный webhook по тому же payment_external_id не должен менять состояние дважды
  Для платежных операций используется тот же идемпотентный ключ, что и для createOrder, если клиент ретраит цепочку

  При успехе → publish PaymentCompletedEvent → RabbitMQ payment.events
                ↓ order-service: PENDING → CONFIRMED + генерирует код заказа
                ↓ payment-service: запись CREDIT в partner_ledger (с T+3 hold)
  При ошибке → publish PaymentFailedEvent → order-service (release box), notification
```

#### notification-service

```
Слушает RabbitMQ queues:
  notification.events     — прямые запросы на уведомления
  order.events            — триггер при ORDER_CREATED, ORDER_STATUS_CHANGED
  payment.events          — триггер при PAYMENT_FAILED
  partner.events          — триггер при PARTNER_APPROVED
  partner.order.events    — новые заказы для партнёра с retry/DLQ

gRPC (внутренние):
  SendNotification(type, userId, templateId, params) → SendResult
  SendBulkPush(userIds[], title, body, locale) → BulkSendResult  — для рекламы

Каналы:
  Push (FCM):  Firebase Admin SDK → iOS + Android
  SMS:         Mobizon API (https://mobizon.kz/help/api-docs)
  Email:       JavaMailSender (SMTP) + шаблоны Thymeleaf
  WebSocket:   STOMP + browser audio cue in Partner Panel

Шаблоны уведомлений (3 языка — KZ/RU/EN):
  ORDER_CREATED:        "Ваш заказ #{orderId} оформлен! Самовывоз: {time}"
  ORDER_READY:          "Заказ #{orderId} готов к выдаче!"
  ORDER_COMPLETED:      "Спасибо! Вы спасли {weight}г еды (+{score} FoodSave Score)"
  PARTNER_APPROVED:     "Ваше заведение одобрено! Начните создавать боксы"
  PAYMENT_FAILED:       "Оплата не прошла. Попробуйте снова"
  PARTNER_NEW_ORDER:    "Новый заказ #{orderId}. Подтвердите за {minutes} минут"
  
Шаблоны хранятся в БД (таблица notification_templates) — редактируемы через Admin
```

#### commission-service

```
REST (внешние — только Admin):
  GET    /api/v1/admin/commissions/global      — текущая глобальная ставка
  PUT    /api/v1/admin/commissions/global      — изменить глобальную ставку
  GET    /api/v1/admin/commissions/partners/{id} — ставка конкретного партнёра
  PUT    /api/v1/admin/commissions/partners/{id} — установить индивидуальную ставку

gRPC (внутренние):
  CalculateCommission(partnerId, orderAmount) → CommissionResponse
  GetEffectiveRate(partnerId) → RateResponse

Логика:
  Если у партнёра есть commission_rate_override → применить её
  Иначе → применить глобальную ставку из Redis cache (TTL 1 минута)
  Изменение глобальной ставки → немедленно в Redis (без деплоя)
  История всех изменений ставок логируется
```

**Definition of Done Спринт 2.2:**
- [ ] Cart-service: add/patch/remove/clear/checkout endpoints + Redis TTL 24h
- [ ] Cart revalidation на GET: unavailable позиции помечаются, не удаляются авто
- [ ] Checkout блокируется если есть unavailable позиции (409 CART_HAS_UNAVAILABLE)
- [ ] Multi-partner checkout: один cart → N orders (по partner_id), atomic rollback при partial failure
- [ ] Полный flow заказа: корзина → checkout → оплата → код заказа → ввод партнёром → завершение
- [ ] partner_ledger: CREDIT при PaymentCompleted (T+3 hold), DEBIT при refund/payout
- [ ] Запрос вывода средств партнёром + ручное одобрение Admin
- [ ] WebSocket доставляет новые заказы на Partner Panel в реалтайм
- [ ] RabbitMQ события: OrderCreated доставляется в notification + analytics
- [ ] Возврат при отмене заказа автоматически обрабатывается
- [ ] Commission рассчитывается корректно для глобальной и индивидуальной ставок
- [ ] Push, SMS и Email уведомления отправляются по всем триггерам (3 языка)

---

## ФАЗА 3 — ФИНАЛИЗАЦИЯ + РЕКЛАМА + QA (Июль, Недели 9–12)

### Спринт 3.1 (Нед 9–10): Дополнительные сервисы + Реклама v2

#### review-service

```
REST (внешние):
  POST   /api/v1/reviews                — оставить отзыв (только после COMPLETED заказа)
  GET    /api/v1/partners/{id}/reviews  — отзывы заведения (пагинация)
  GET    /api/v1/partners/{id}/rating   — агрегированный рейтинг
  # Admin
  PUT    /api/v1/admin/reviews/{id}/moderate  — модерировать отзыв
  DELETE /api/v1/admin/reviews/{id}           — удалить

Логика:
  Один отзыв на один completed заказ (constraint: UNIQUE order_id)
  Автоматическая агрегация рейтинга при новом отзыве (materialized view PostgreSQL)
  Модерация: фильтрация нецензурных слов + ручная модерация admin
```

#### loyalty-service

```
REST (внешние):
  GET    /api/v1/loyalty/score          — FoodSave Score текущего пользователя
  GET    /api/v1/loyalty/achievements   — бейджи и достижения
  GET    /api/v1/loyalty/referral       — мой реферальный код + статистика
  POST   /api/v1/loyalty/promo/apply    — применить промокод к заказу
  
  # Admin
  POST   /api/v1/admin/promo/create     — создать промокод
  GET    /api/v1/admin/promo            — список промокодов
  PUT    /api/v1/admin/promo/{id}       — редактировать

Слушает RabbitMQ:
  ORDER_COMPLETED → начислить FoodSave Score (формула: вес_еды * коэффициент)

FoodSave Score система:
  1 кг спасённой еды = 10 очков
  Уровни: Новичок (0-100) → Эко-Герой (100-500) → Хранитель (500-2000) → Легенда (2000+)
  Бейджи: "Первый бокс", "10 боксов", "100 кг еды", "Пригласил 3 друзей"

Промокоды:
  Типы: PERCENTAGE (скидка %), FIXED (фиксированная скидка), FREE_BOX
  Ограничения: max_uses, valid_from, valid_to, min_order_amount
  Одноразовые / многоразовые (для партнёра, для платформы)
```

#### analytics-service

```
Только внутреннее + Admin API:
  GET /api/v1/admin/analytics/dashboard  — метрики платформы
  GET /api/v1/admin/analytics/partners   — отчёт по партнёрам
  GET /api/v1/partners/me/analytics      — аналитика для конкретного партнёра
  GET /api/v1/admin/analytics/funnel      — конверсия по шагам
  GET /api/v1/admin/analytics/cohorts     — retention cohort analysis
  GET /api/v1/admin/analytics/revenue     — revenue breakdown по городам/категориям/часам
  GET /api/v1/admin/analytics/health      — partner health score

Использует: Read Replica PostgreSQL (никаких нагрузок на Primary)
Слушает RabbitMQ все события → агрегирует в analytics таблицы
Ключевые метрики: DAU/MAU, GMV, спасённая еда (кг), активные партнёры, avg order value,
  boxes_sold_total, revenue_kzt_total, box_fill_rate, cohort_retention, funnel_conversions,
  churn_prediction, partner_ltv, order_confirm_latency, dispute_rate

gRPC:
  GetPartnerStats(partnerId, period) → PartnerStatsResponse
  GetPlatformStats(period) → PlatformStatsResponse
```

#### security-baseline

```
Обязательные стандарты:
  - единая audit_log table во всех сервисах или shared schema для Admin/Partner critical actions
  - account takeover protection: alerts при смене phone/email, смене пароля, смене device/session, token revocation
  - secrets управляются через Vault, а не через plain K8s Secrets для prod
  - все критичные side effects идут через transaction + outbox, не напрямую из controller/service callback
```

#### advertising-service (полная имплементация)

```
REST (внешние — Admin):
  POST   /api/v1/admin/ads/campaigns         — создать кампанию
  GET    /api/v1/admin/ads/campaigns         — список кампаний
  PUT    /api/v1/admin/ads/campaigns/{id}    — редактировать
  POST   /api/v1/admin/ads/campaigns/{id}/activate  — активировать
  POST   /api/v1/admin/ads/campaigns/{id}/pause     — остановить
  GET    /api/v1/admin/ads/campaigns/{id}/stats     — статистика

REST (внутренние/мобильные — через API Gateway):
  GET    /api/v1/ads/banners?placement=&locale=&city=  — активные баннеры
  POST   /api/v1/ads/impressions               — трекинг показа

gRPC (внутренние):
  GetActiveBanners(placement, locale, cityId, userId) → BannersResponse
  TrackImpression(campaignId, userId, placement) → Empty
  GetGeoTargetedAds(lat, lng, userId, cityId) → AdsResponse

Слушает RabbitMQ:
  ad.events: AD_IMPRESSION → incrementSpend, checkBudget
  
Геотаргетинг логика:
  При каждом запросе координат пользователя → 
    SELECT campaigns WHERE type = GEO_PUSH AND ST_DWithin(geo_point, user_point, geo_radius)
    AND frequency_cap: count impressions за неделю < frequency_cap_per_week
    → push через notification-service gRPC SendNotification()
  
Frequency Capping (Redis):
  Key: ad:freq:{userId}:{campaignId}:{week}
  Value: counter (INCR)
  TTL: 7 дней
  При counter >= frequency_cap_per_week → пропустить показ
  
Scheduled Tasks (@Scheduled):
  Каждую минуту: активировать/деактивировать кампании по start_at/end_at
  Каждый час: geo-push для активных гео-кампаний
  Ежедневно: отчёт по spend/budget
  Все scheduled jobs должны быть защищены ShedLock или Quartz Clustered при 2+ репликах
  Иначе job запускается параллельно на каждом pod и дублирует рассылки
```

#### Jowi POS адаптер (адаптер #2)

```java
@Component
public class JowiAdapter implements IPosAdapter {
    @Override public String getPosName() { return "jowi"; }
    
    @Override
    public List<MenuItem> fetchMenu(String partnerId) {
        // GET https://api.jowi.club/v001/restaurants/{restaurantId}/categories
        // GET https://api.jowi.club/v001/restaurants/{restaurantId}/dishes
        // Auth: api_key в query параметре
    }
    // ... остальные методы
}
```

**Definition of Done Спринт 3.1:**
- [ ] Отзыв можно оставить только после completed заказа (constraint работает)
- [ ] FoodSave Score начисляется после каждого completed заказа
- [ ] Промокоды создаются, применяются, ограничения соблюдаются
- [ ] Analytics dashboard показывает корректные метрики (read replica)
- [ ] Рекламные баннеры возвращаются по placement + locale + city
- [ ] Frequency capping работает (Redis counter)
- [ ] Geo-targeted push отправляется при попадании в гео-фенс
- [ ] Jowi POS адаптер: fetchMenu() работает

---

### Спринт 3.2 (Нед 11–12): QA, Нагрузка, Security Audit

#### Unit тесты (JUnit 5 + Mockito) — цель ≥ 80% критических сервисов

```
Приоритет 1 (ОБЯЗАТЕЛЬНО):
  □ order-service: createOrder(), cancelOrder(), validateOrderCode()
  □ payment-service: initiatePayment(), processWebhook(), processRefund()
  □ box-service: reserveBox(), releaseBox() — атомарность
  □ commission-service: calculateCommission() — все случаи (global, override)
  □ auth-service: OTP rate limiting, token validation

Приоритет 2:
  □ loyalty-service: promo validation logic, score calculation
  □ advertising-service: frequency capping, geo targeting
  □ menu-service: CSV/Excel import parsing
```

#### Integration тесты (Testcontainers)

```java
// Пример для order-service
@SpringBootTest
@Testcontainers
class OrderServiceIntegrationTest {
    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgis/postgis:16-3.4");
    
    @Container
    static RabbitMQContainer rabbitmq = new RabbitMQContainer("rabbitmq:3.13-management");
    
    @Test
    void createOrder_shouldReserveBoxAndPublishEvent() { ... }
    
    @Test
    void cancelOrder_shouldReleaseBoxAndRefund() { ... }
    
    @Test
    void validateOrderCode_shouldCompleteOrder() { ... }
}
```

#### Contract тесты (Spring Cloud Contract)

```
□ order-service ↔ box-service: reserveBox contract
□ order-service ↔ payment-service: initiatePayment contract
□ order-service ↔ commission-service: calculateCommission contract
□ notification-service ↔ order-service: event contracts
```

#### Нагрузочное тестирование (Gatling)

```scala
// src/gatling/GetBoxesSimulation.scala
class GetBoxesSimulation extends Simulation {
  val scn = scenario("Get Nearby Boxes")
    .exec(http("get boxes").get("/api/v1/boxes?lat=51.18&lng=71.45&radius=5000"))
    
  setUp(
    scn.inject(
      rampUsersPerSec(10) to 100 during 60.seconds,   // разгон
      constantUsersPerSec(100) during 120.seconds      // 1000 req/10 сек = 100/сек
    )
  ).assertions(
    global.responseTime.percentile3.lt(200),           // p95 < 200ms
    global.successfulRequests.percent.gt(99)
  )
}
```

**Сценарии нагрузочного тестирования:**
- GET /api/v1/boxes/nearby — 100 req/sec → p95 < 200ms
- POST /api/v1/orders — 50 req/sec → p95 < 500ms
- WebSocket partner connections — 1000 одновременных подключений

#### Security Audit

```
OWASP ZAP автоматическое сканирование:
  □ Все публичные эндпоинты API Gateway
  □ Проверка: SQL injection, XSS, CSRF, open redirects
  □ Результат: 0 критических, < 5 Medium уязвимостей

OWASP Dependency Check:
  □ Все Gradle зависимости на CVE
  □ Автоматически в GitHub Actions CI

Ручная проверка:
  □ JWT валидация — попытка подделки токена
  □ Rate limiting OTP — проверка обхода
  □ Partner isolation — партнёр А не видит данные партнёра Б
  □ Admin endpoints — доступны только с ролью ADMIN
  □ File upload — только разрешённые типы, нет path traversal
```

**Definition of Done Спринт 3.2 (= Production Ready):**
- [ ] Test Coverage ≥ 80% для: order, payment, box, commission, auth сервисов
- [ ] Все integration тесты зелёные (Testcontainers)
- [ ] Contract тесты: 0 нарушений контрактов
- [ ] Gatling: 100 req/sec → p95 < 200ms для GET boxes, p95 < 500ms для POST order
- [ ] OWASP ZAP: 0 критических уязвимостей
- [ ] OWASP Dependency Check: 0 Critical CVE
- [ ] Partner isolation тест: партнёр А не может получить данные партнёра Б (403)
- [ ] Admin endpoints: 401 без токена, 403 с токеном CUSTOMER/PARTNER

---

## ПРОГРЕСС ТРЕКИНГ

### Чеклист по сервисам

| Сервис | REST API | gRPC | RabbitMQ | Tests | OpenAPI |
|--------|----------|------|----------|-------|---------|
| api-gateway | ☐ | — | — | ☐ | — |
| auth-service | ☐ | ☐ | — | ☐ | ☐ |
| user-service | ☐ | ☐ | — | ☐ | ☐ |
| partner-service | ☐ | ☐ | ☐ | ☐ | ☐ |
| file-service | ☐ | — | — | ☐ | ☐ |
| menu-service | ☐ | ☐ | — | ☐ | ☐ |
| pos-integration-service | — | ☐ | — | ☐ | — |
| box-service | ☐ | ☐ | ☐ | ☐ | ☐ |
| geo-service | ☐ | ☐ | — | ☐ | ☐ |
| order-service | ☐ | ☐ | ☐ | ☐ | ☐ |
| payment-service | ☐ | ☐ | ☐ | ☐ | ☐ |
| notification-service | — | ☐ | ☐ | ☐ | — |
| commission-service | ☐ | ☐ | — | ☐ | ☐ |
| review-service | ☐ | — | ☐ | ☐ | ☐ |
| loyalty-service | ☐ | — | ☐ | ☐ | ☐ |
| analytics-service | ☐ | ☐ | ☐ | ☐ | ☐ |
| advertising-service | ☐ | ☐ | ☐ | ☐ | ☐ |

### Ключевые даты

| Дата | Milestone |
|------|-----------|
| Май нед 1-2 | Infrastructure UP (Docker Compose + Keycloak + RabbitMQ + CI) |
| Май нед 3-4 | FOODSAVE ID работает, Auth flow complete |
| Июнь нед 1-2 | Menu + POS sync (Poster) + Geo работают |
| Июнь нед 3-4 | Orders + Payment + WebSocket готовы |
| Июль нед 1-2 | Review + Loyalty + Advertising v2 готовы |
| Июль нед 3 | Feature Freeze — только bug fixes |
| Июль нед 4 | Нагрузочное + Security Audit пройдены |
| Авг нед 1-2 | Production Deploy |

---

## ФАЗА 4 — FOODSAVE PRO BACKEND (Авг, Недели 13-14)

Backend changes для запуска объединённого приложения FoodSave Pro
(PARTNER_OWNER + PARTNER_MANAGER + PARTNER_STAFF + ADMIN + SUPER_ADMIN).

Customer Mobile = отдельный app, использует существующие endpoints.

### Спринт 4.1 (Нед 13): Identity & Staff Management

#### user-service
```
REST (новые):
  GET    /api/v1/me                            — главный shell-detector
                                                  агрегирует partner (gRPC), loyalty (gRPC), notifications
                                                  возвращает roles + partner + capabilities + minAppVersion
  POST   /api/v1/me/switch-context             — для multi-role пользователей
                                                  возвращает обновлённый JWT с active_context claim
  GET    /api/v1/me/feature-flags              — список enabled feature flags

gRPC (внутренние, для других сервисов):
  GetUserProfile(userId) → ProfileResponse
```

#### partner-service
```
Миграция v1.2.0:
  CREATE TABLE partners.partner_invitations (
      id UUID PRIMARY KEY,
      partner_id UUID NOT NULL REFERENCES partners.partners(id),
      email VARCHAR(255) NOT NULL,
      role VARCHAR(32) NOT NULL,        -- MANAGER | STAFF
      token VARCHAR(64) NOT NULL UNIQUE,
      status VARCHAR(16) NOT NULL DEFAULT 'PENDING',  -- PENDING | ACCEPTED | EXPIRED | REVOKED
      expires_at TIMESTAMPTZ NOT NULL,
      created_by UUID NOT NULL,
      created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
      accepted_at TIMESTAMPTZ
  );

REST (новые):
  POST   /api/v1/partners/me/staff/invite         — OWNER: создать инвайт {email, role}
  POST   /api/v1/staff/invitations/{token}/accept — (no auth) принять
  GET    /api/v1/partners/me/staff                — OWNER/MANAGER
  PATCH  /api/v1/partners/me/staff/{id}           — OWNER: смена роли
  DELETE /api/v1/partners/me/staff/{id}           — OWNER: soft deactivate

  GET    /api/v1/partners/me/dashboard            — today metrics + balance + alerts (агрегатор)
```

**Definition of Done Спринт 4.1:**
- [ ] GET /me возвращает shell context (CUSTOMER/PARTNER/ADMIN) на основе ролей JWT
- [ ] Инвайт-флоу: owner → email с токеном → новый user принимает → создан Keycloak user + partner_staff row
- [ ] Owner может видеть всех staff, менеджер видит, но не управляет
- [ ] /partners/me/dashboard собирает данные с 4 сервисов (orders/payments/boxes/reviews) ≤ 200ms p95
- [ ] capabilities в /me — defence in depth (фронт скрывает кнопки + backend всё равно проверяет @PreAuthorize)

---

### Спринт 4.2 (Нед 14): Admin Console + Notifications routing

#### analytics-service (расширение)
```
Миграция v1.2.0:
  CREATE TABLE analytics.admin_inbox (
      id UUID PRIMARY KEY,
      event_type VARCHAR(64) NOT NULL,            -- PARTNER_PENDING_MODERATION | PAYOUT_REQUESTED | SECURITY_ALERT | FRAUD_SIGNAL
      severity VARCHAR(16) NOT NULL,              -- INFO | WARNING | CRITICAL
      resource_type VARCHAR(64),
      resource_id UUID,
      title VARCHAR(255) NOT NULL,
      body TEXT,
      assigned_to UUID,                           -- NULL = unassigned
      status VARCHAR(16) NOT NULL DEFAULT 'OPEN', -- OPEN | ACKED | RESOLVED | DISMISSED
      resolved_by UUID,
      resolved_at TIMESTAMPTZ,
      created_at TIMESTAMPTZ NOT NULL DEFAULT now()
  );
  CREATE INDEX ix_admin_inbox_open ON analytics.admin_inbox (created_at DESC) WHERE status = 'OPEN';

REST (новые):
  GET    /api/v1/admin/dashboard            — KPI + queue counts + security alerts
  GET    /api/v1/admin/inbox?status=OPEN    — feed для admin
  POST   /api/v1/admin/inbox/{id}/action    — quick approve/reject (Idempotency-Key)
                                              body: {action: ACK|RESOLVE|DISMISS, note?}
  GET    /api/v1/admin/audit-log            — cross-service audit search
```

#### notification-service
```
Миграция v1.2.0:
  ALTER TABLE notifications.user_devices
      ADD COLUMN app_context VARCHAR(16) NOT NULL DEFAULT 'CUSTOMER';
  -- values: CUSTOMER | PARTNER_PRO | ADMIN
  CREATE INDEX ix_user_devices_context ON notifications.user_devices (user_id, app_context)
      WHERE is_active = TRUE;

REST (обновлено):
  POST /api/v1/notifications/devices — теперь принимает {fcmToken, appContext, platform, locale}
                                       один user может иметь устройства в разных контекстах одновременно

NotificationService.send() routing:
  - template name ends with _PARTNER → fetch devices с app_context = PARTNER_PRO
  - template name ends with _ADMIN   → fetch devices с app_context = ADMIN
  - template name ends with _CUSTOMER→ fetch devices с app_context = CUSTOMER
  - без суффикса — broadcast на все active devices
```

#### user-service (sessions)
```
Миграция v1.2.0:
  CREATE TABLE users.user_sessions (
      id UUID PRIMARY KEY,
      user_id UUID NOT NULL,
      device_name VARCHAR(255),
      device_os VARCHAR(64),
      app_version VARCHAR(32),
      app_context VARCHAR(16) NOT NULL,
      ip_address VARCHAR(45),
      last_seen_at TIMESTAMPTZ NOT NULL DEFAULT now(),
      created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
      revoked_at TIMESTAMPTZ
  );
  CREATE INDEX ix_user_sessions_active ON users.user_sessions (user_id) WHERE revoked_at IS NULL;

REST (новые):
  GET    /api/v1/me/sessions
  DELETE /api/v1/me/sessions/{id}
  POST   /api/v1/me/logout-all-devices
  GET    /api/v1/admin/users/{id}/sessions      — SUPER_ADMIN
  POST   /api/v1/admin/users/{id}/revoke-all    — SUPER_ADMIN (step-up required)
```

**Definition of Done Спринт 4.2:**
- [ ] Admin Inbox: пополняется через RabbitMQ listeners (partner.registered, payout.requested, security.fraud)
- [ ] Quick action POST /admin/inbox/{id}/action идемпотентна по Idempotency-Key
- [ ] app_context push routing: новый заказ → push только на PARTNER_PRO устройства, спасибо за покупку → только CUSTOMER
- [ ] /me/sessions показывает все мои devices с last_seen
- [ ] /admin/users/{id}/revoke-all-sessions требует step-up auth (TODO Phase 5)

---

## ФАЗА 3 — ADMIN / PARTNER / MOBILE CONTOURS (новый ТЗ)

> Добавлено по новому ТЗ (Partner Panel, Admin Console, Customer App). Строим
> недостающие контуры по одному целиком. «Целиком» = entity + Liquibase + REST +
> gRPC (если межсервис) + RabbitMQ events + минимальные тесты. Существующий код
> не трогаем. Полный статус-аудит — в `01_ARCHITECTURE_AND_SERVICES.md §15–16`.

### Спринт 3.1 — Support / Disputes / Refunds (новый `support-service`)

**Цель:** единый контур обращений, споров и возвратов для Mobile / Partner / Admin.

```
Сервис:  support-service  (HTTP 8098, gRPC 9098, schema: support)
Wiring:  settings.gradle, docker-compose.yml, config-server, proto/support_service.proto
Шаблон:  копируем структуру order-service (api/application/domain/grpc/config + outbox)

Schema (v1.0.0__init.sql):
  tickets, ticket_messages (internal-note flag), disputes,
  refund_requests (state-machine + SLA timestamps + evidence photo keys),
  support_audit

REST:
  Customer:  POST /api/v1/support/tickets, GET /api/v1/support/tickets, GET /{id},
             POST /{id}/messages, POST /api/v1/orders/{id}/dispute,
             POST /api/v1/orders/{id}/refund-request
  Partner:   POST /api/v1/partner/orders/{id}/support
  Admin:     GET/PATCH refund-requests|tickets|disputes, POST .../{id}/decision,
             assign, internal-notes, status transitions

gRPC:  OpenDisputeForOrder, GetTicketCountByUser, CountOpenForAdminInbox
Events: consume order.completed/cancelled (eligibility);
        publish dispute.opened, refund.requested, review.flagged → analytics admin-inbox
Refund: Approved → gRPC payment.processRefund + ledger REFUND_DEBIT + loyalty bonus-return
```

**DoD 3.1:**
- [ ] refund_requests state-machine с guard (нельзя Approve дважды; один open dispute на заказ)
- [ ] SLA breach флаг (порог из конфига) подсвечивается в admin-листе
- [ ] Approved refund реально вызывает payment.processRefund + создаёт ledger REFUND_DEBIT
- [ ] evidence-фото ≤ 3, проходят через file-service
- [ ] dispute.opened/refund.requested долетают до analytics admin-inbox
- [ ] unit-тесты: переходы статусов, SLA, eligibility

### Спринт 3.2 — Box Templates + Schedule (расширение `box-service`)

```
Schema (v1.3.0__templates_and_schedule.sql):
  box_templates (name, category, photo, pickup-rules, default discount %, default qty, archived)
  box_schedule_rules (template_id, cadence daily|weekdays-mask|interval-N, run-time, start/end, qty, active)
  box_schedule_runs (ran_at, rule, created_box_id, status/error)

REST:  /api/v1/box-templates CRUD + create-box-from-template,
       /api/v1/box-schedule-rules CRUD + next-run preview,
       /api/v1/box-schedule-runs history,
       per-box view/click ingestion + change-history
Scheduler: @Scheduled reconciler материализует due-правила → существующий box-create путь → run row + box.created
```

**DoD 3.2:**
- [ ] cadence next-run расчёт покрыт тестами (daily / weekdays / interval)
- [ ] template → box prefill переносит цену/скидку/qty/pickup
- [ ] идемпотентный run: одно правило не создаёт дубль за одно окно
- [ ] change-history пишет каждое изменение цены/кол-ва/статуса бокса

### Спринт 3.3 — Admin BI Analytics (расширение `analytics-service`)

```
Tables/rollups: cohort_retention, funnel_steps, user_ltv, unit_economics_daily (+ reuse order_facts)
Jobs: scheduled aggregation (partner_daily / platform_daily / новые rollups) — сейчас отсутствуют
REST (admin): cohort matrix, retention curve D1..D90, conversion funnel, LTV by city/segment,
              unit-economics, marketplace liquidity/sell-through, geo gap-analysis,
              forecasting (moving-average baseline), promo/referral/notification/story-banner analytics
Partner:  box-comparison analytics (экран 21)
```

**DoD 3.3:**
- [ ] rollup job корректно агрегирует seeded order_facts (тест)
- [ ] funnel drop-off математика покрыта тестом
- [ ] cohort matrix endpoint отдаёт heatmap-данные за период

### Спринт 3.4 — Automation + Roles + Fraud (новый платформенный сервис)

```
Roles & Permissions: admin_roles, role_permissions matrix, admin_users; enforcement в shared-security; CRUD + audit
Automation Rules:    automation_rules (trigger/condition/action JSON), automation_executions;
                     hooks на события (low-stock, rating-drop, refund-rate, inactivity);
                     actions = push / admin-task / risk-flag / status-change; dry-run preview → audit_log
Fraud / Risk:        fraud_signals, fraud_scores, device_links; threshold config;
                     one-screen block action → suspend; feeds admin-inbox
Audit:               shared-domain AuditLog пишется на каждую admin-мутацию (cross-cutting)
```

**DoD 3.4:**
- [ ] permission-deny путь тестируется (роль без права → 403)
- [ ] rule evaluation + dry-run покрыты тестом
- [ ] fraud-threshold trigger создаёт fraud_signal + admin-inbox item
- [ ] каждая admin-мутация оставляет запись в audit_log
