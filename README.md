# foodsave_course

Course repository for the graduation project **FoodSave: A Digital Platform for Discounted Food Sales and Food Waste Reduction**. Student: Bekhruz Tokhtamishov.

| Path | What |
|---|---|
| `docs/pa1/Project_Charter_FoodSave.pdf` | Practical task 1 — Project Charter and initial plan |
| `docs/pa1/PA1_Report_FoodSave.pdf` | PA1 — Problem Definition and Related Work |
| `docs/ai-log.md` | AI use log |
| everything else | Copy of the platform code (state of commit `883048b`, 8 December 2026 — prior work) |

This copy has no commit history and no server files: server addresses, the operations guide, deployment scripts and real passwords are removed or replaced with placeholders. The main repository with the full history is private: https://github.com/foodsave-kz/foodsave-backend

---

# foodsave-backend

FoodSave.kz — FoodTech-маркетплейс спасения еды: кафе, пекарни и магазины продают излишки в «сюрприз-боксах» со скидкой 50–70% вместо утилизации.

**Стек:** Java 21 · Spring Boot · PostgreSQL 16 + PostGIS · Redis 7 · RabbitMQ · gRPC · Keycloak · Kubernetes.

## Архитектура

Слои: клиенты → API Gateway → 17 микросервисов (gRPC между собой) → шина событий → хранилища → внешние интеграции.

![Архитектура FoodSave — слои, сервисы, gRPC, шина событий, данные, внешние интеграции](docs/images/architecture.png)

> Редактируемый источник: [`foodsave-architecture.excalidraw`](foodsave-architecture.excalidraw) — открыть на [excalidraw.com](https://excalidraw.com) → Open.

### Сага заказа / оплаты

Сквозной поток: checkout → проверка наличия → резерв бокса под distributed lock → split-оплата через Paylink → webhook → `payment.completed` → подтверждённый заказ с одноразовым кодом.

![Сага заказа/оплаты — checkout → reserve (Redisson lock) → split-оплата Paylink → webhook → payment.completed → order code](docs/images/saga.png)

> Редактируемый источник: [`foodsave-order-saga.excalidraw`](foodsave-order-saga.excalidraw) — открыть на [excalidraw.com](https://excalidraw.com) → Open.

## Документация

- Спецификация: [`md_files/01_ARCHITECTURE_AND_SERVICES.md`](md_files/01_ARCHITECTURE_AND_SERVICES.md), [`02_PHASES_AND_SPRINTS.md`](md_files/02_PHASES_AND_SPRINTS.md), [`03_SECURITY_AND_STANDARDS.md`](md_files/03_SECURITY_AND_STANDARDS.md)
- API-документация (Mintlify): каталог [foodsave-documentation](https://docs.foodsave.kz/)
