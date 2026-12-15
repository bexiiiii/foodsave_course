# FoodSave QR

Самостоятельное приложение динамических QR-ссылок для `qr.foodsave.kz`.

- Go API отвечает за `/go/*`, UTM-метки, счётчики и изменение ссылок.
- Next.js даёт простую панель без экрана входа и PNG QR-коды.
- Данные хранятся в одном JSON-файле на Docker volume; внешняя БД не нужна.

## Локальный запуск

```bash
cp .env.example .env
# заменить внутренний QR_ADMIN_TOKEN
docker compose up --build
```

Панель: `http://localhost:8088`. Пример редиректа: `http://localhost:8088/go/tshirt`.

Без Docker:

```bash
cd backend && QR_ADMIN_TOKEN=dev-token QR_PUBLIC_BASE_URL=http://localhost:8098 go run ./cmd/server
cd frontend && npm install && QR_API_ORIGIN=http://localhost:8098 QR_ADMIN_TOKEN=dev-token npm run dev
```

## Production

Подробная инструкция для текущего сервера: [DEPLOY.md](DEPLOY.md).

## Публичные ссылки

| QR | Стабильная ссылка | UTM campaign |
|---|---|---|
| T-shirt | `https://qr.foodsave.kz/go/tshirt` | `tshirt` |
| Stand | `https://qr.foodsave.kz/go/stand` | `stand` |
| B2C | `https://qr.foodsave.kz/go/b2c` | `b2c` |
| B2B | `https://qr.foodsave.kz/go/b2b` | `b2b` |
| Social | `https://qr.foodsave.kz/go/social` | `social` |

По умолчанию все пять ссылок ведут на `https://foodsave.kz`. Перед печатью QR задайте фактические destination в панели.
