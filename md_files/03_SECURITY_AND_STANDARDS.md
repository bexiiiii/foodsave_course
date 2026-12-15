# FoodSave.kz — Backend Master Prompt
## Файл 3: Безопасность, Стандарты и DevOps

> **Область применения:** Backend только (Java 21 + Spring Boot 3)
> **Принцип:** Security by Design — безопасность закладывается с первого коммита, не добавляется потом

---

## 1. МОДЕЛЬ УГРОЗ (THREAT MODEL)

### 1.1 Основные угрозы для FoodSave.kz

| Угроза | Риск | Митигация |
|--------|------|-----------|
| Угон аккаунта партнёра | Высокий | MFA (TOTP), Keycloak session management |
| Подбор кода заказа | Высокий | 6-знач. код, UNIQUE в активном окне на партнёра, 5 неверных вводов / 5 мин → блок 15 мин, TTL до pickup_window_end+15м |
| Утечка кода заказа в логах | Средний | В логах хранится только хэш (SHA-256), plaintext-код только до COMPLETED |
| Фрод при выводе средств партнёра | Критический | Hold T+3 после ORDER_COMPLETED, ручное approval ADMIN, верификация реквизитов, лимит 1 активный payout, audit log |
| Account takeover (смена телефона/email/пароля) | Критический | Alert + step-up verification + session/token revocation |
| Накрутка промокодов | Высокий | Rate limiting, одноразовые коды, Redis counter |
| Перебор OTP | Высокий | 3 попытки/5 минут на номер (Redis) |
| SQL Injection | Высокий | Только JPA/PreparedStatement |
| Доступ к данным другого партнёра | Критический | Row-level security по partner_id |
| DDoS на API Gateway | Средний | Cloudflare + Rate Limiting |
| Утечка секретов | Критический | K8s Secrets + Vault, CI checks |
| Insecure POS credentials | Высокий | Шифрование AES-256 в БД |
| Payment fraud | Критический | PCI DSS via gateway, не хранить данные карт |
| Абуз корзины (DoS через бесконечный add) | Средний | Rate-limit 60 add/patch /5мин/user, max 20 позиций в корзине, TTL 24h, ownership check по JWT subject |
| Checkout с устаревшим стоком (overselling) | Высокий | Revalidation каждой позиции на GET /cart + POST /checkout. Блок 409 CART_HAS_UNAVAILABLE если хоть одна позиция unavailable. Атомарная резервация фактически только в order-service.reserveBox (под Redisson lock) |
| Подмена цены через клиент | Средний | Cart хранит snapshot price, но фактическая цена при checkout берётся ТЕКУЩАЯ из box-service.getBox (server-side authoritative) |

---

## 2. АУТЕНТИФИКАЦИЯ И АВТОРИЗАЦИЯ

### 2.1 Keycloak — единственный источник истины

```
ПРАВИЛО: ни один сервис НЕ выпускает токены самостоятельно.
Все токены — только из Keycloak realm: foodsave

Каждый микросервис:
  - Является OAuth2 Resource Server
  - Валидирует JWT через JWKS endpoint Keycloak
  - spring.security.oauth2.resourceserver.jwt.issuer-uri: 
    http://keycloak.foodsave-system.svc.cluster.local:8080/realms/foodsave
```

### 2.2 JWT настройки

```yaml
Token Settings (в Keycloak):
  Access Token Lifespan:    15 минут
  Refresh Token Lifespan:   30 дней
  Session Max:              8 часов (web), 30 дней (mobile)
  Algorithm:                RS256 (асимметричный, публичный ключ через JWKS)
  
Custom Claims (Keycloak Mapper):
  foodsave_id:    из атрибута пользователя
  partner_id:     из атрибута пользователя (для PARTNER роли)
  locale:         из атрибута пользователя
  phone_verified: boolean
```

### 2.3 Spring Security Resource Server (каждый сервис)

```java
@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        return http
            .csrf(csrf -> csrf.disable())                    // REST API, нет state
            .sessionManagement(sm -> sm
                .sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .oauth2ResourceServer(oauth2 -> oauth2
                .jwt(jwt -> jwt.jwtAuthenticationConverter(keycloakJwtConverter())))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/actuator/health", "/actuator/info").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/public/**").permitAll()
                .requestMatchers("/api/v1/admin/**").hasRole("ADMIN")
                .requestMatchers("/api/v1/partners/me/**").hasAnyRole("PARTNER", "PARTNER_STAFF")
                .anyRequest().authenticated())
            .build();
    }

    @Bean
    public JwtAuthenticationConverter keycloakJwtConverter() {
        JwtGrantedAuthoritiesConverter grantedAuthoritiesConverter = 
            new JwtGrantedAuthoritiesConverter();
        grantedAuthoritiesConverter.setAuthoritiesClaimName("realm_access.roles");
        grantedAuthoritiesConverter.setAuthorityPrefix("ROLE_");
        
        JwtAuthenticationConverter jwtAuthenticationConverter = new JwtAuthenticationConverter();
        jwtAuthenticationConverter.setJwtGrantedAuthoritiesConverter(grantedAuthoritiesConverter);
        return jwtAuthenticationConverter;
    }
}

// Использование аннотаций для контроля доступа
@RestController
public class PartnerController {
    
    @GetMapping("/api/v1/admin/partners")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Page<PartnerDto>> getAllPartners(...) { ... }
    
    @GetMapping("/api/v1/partners/me")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_STAFF')")
    public ResponseEntity<PartnerDto> getMyPartner(...) { ... }
    
    // КРИТИЧЕСКИ ВАЖНО: партнёр видит ТОЛЬКО свои данные
    @GetMapping("/api/v1/partners/{partnerId}/orders")
    @PreAuthorize("hasRole('PARTNER') and #partnerId == authentication.principal.claims['partner_id']")
    public ResponseEntity<Page<OrderDto>> getPartnerOrders(@PathVariable String partnerId) { ... }
}
```

### 2.4 RBAC матрица доступа

| Endpoint | CUSTOMER | PARTNER | PARTNER_STAFF | ADMIN | SUPER_ADMIN |
|----------|----------|---------|---------------|-------|-------------|
| GET /api/v1/boxes/nearby | ✅ | ✅ | ✅ | ✅ | ✅ |
| POST /api/v1/orders | ✅ | ❌ | ❌ | ❌ | ✅ |
| POST /api/v1/boxes | ❌ | ✅ | ✅ | ❌ | ✅ |
| GET /api/v1/partners/me/orders | ❌ | ✅ | ✅ | ❌ | ✅ |
| GET /api/v1/partners/me/finances | ❌ | ✅ | ❌ | ❌ | ✅ |
| GET /api/v1/admin/** | ❌ | ❌ | ❌ | ✅ | ✅ |
| PUT /api/v1/admin/commissions/** | ❌ | ❌ | ❌ | ✅ | ✅ |
| DELETE /api/v1/admin/partners/** | ❌ | ❌ | ❌ | ❌ | ✅ |

### 2.5 Idempotency и replay-safe write paths

```java
// Базовый паттерн для критичных POST запросов
public interface IdempotencyService {
  Optional<IdempotentResponse> findByKey(String key, String actorId, String endpoint);
  void save(String key, String actorId, String endpoint, String requestHash, String responseBody);
}

// Рекомендованный TTL для stored responses: 24 часа
// Идемпотентность обязательна для:
// - POST /api/v1/orders
// - POST /api/v1/payments/initiate
// - POST /api/v1/payments/webhook processing
// - cancel/retry flows с refund/release side effects
```

### 2.6 Гарантии резервирования остатков

```java
// reserveBox и похожие write-paths должны держать distributed lock
// Redis lock key: box:{boxId}
// Lease time обязан быть меньше timeout транзакции и внешнего RPC
// После захвата lock всегда делать second check в БД перед decrement stock
```

### 2.7 Transactions и outbox pattern

```java
// Все критичные write flows — внутри явной transaction boundary
// Event публикация наружу — через outbox table, не напрямую из business logic
// Это обязательно для order/payment/refund/payout/partner approval flows
```

---

## 3. OTP И RATE LIMITING

### 3.1 SMS OTP защита

```java
// OTP Rate Limiter через Redis
@Component
public class OtpRateLimiter {
    private final RedisTemplate<String, Integer> redis;
    
    // Ключи Redis:
    // otp:rate:{phone}      — счётчик попыток (TTL 5 минут)
    // otp:block:{phone}     — флаг блокировки (TTL 30 минут)
    // otp:code:{phone}      — сам код (TTL 5 минут)
    
    private static final int MAX_ATTEMPTS = 3;
    private static final Duration RATE_WINDOW = Duration.ofMinutes(5);
    private static final Duration BLOCK_DURATION = Duration.ofMinutes(30);
    
    public boolean checkAndIncrement(String phone) {
        String blockKey = "otp:block:" + phone;
        if (Boolean.TRUE.equals(redis.hasKey(blockKey))) {
            throw new OtpBlockedException("Номер заблокирован на 30 минут");
        }
        
        String rateKey = "otp:rate:" + phone;
        Long count = redis.opsForValue().increment(rateKey);
        if (count == 1) {
            redis.expire(rateKey, RATE_WINDOW);
        }
        if (count > MAX_ATTEMPTS) {
            redis.opsForValue().set(blockKey, 1, BLOCK_DURATION);
            throw new OtpRateLimitException("Превышен лимит попыток");
        }
        return true;
    }
}

// OTP генерация и хранение
// 6 цифр, cryptographically random (SecureRandom)
// TTL в Redis: 5 минут
// После успешной верификации — немедленно удалить из Redis
```

### 3.2 API Gateway Rate Limits

```yaml
# Конфигурация Spring Cloud Gateway
Rate Limits:
  По умолчанию (CUSTOMER):    100 req/min на JWT subject
  Партнёр (PARTNER):          1000 req/min на JWT subject  
  Admin (ADMIN):              5000 req/min на JWT subject
  OTP endpoint:               3 req/5min на IP адрес
  Загрузка файлов:            10 req/min на JWT subject
  
Реализация: Redis + Spring Cloud Gateway RequestRateLimiter
KeyResolver: JWT subject (для authenticated), IP (для public)

При превышении: HTTP 429 Too Many Requests
  Response headers: X-RateLimit-Remaining, X-RateLimit-Reset
```

### 3.2.1 Cart-service rate limiting

```
Per-user Redis-counters (отдельно от gateway-уровневых):
  cart:rl:add:{userId}        — TTL 5 мин, max 60        (POST /cart/items + PATCH)
  cart:rl:checkout:{userId}   — TTL 1 мин,  max 3        (POST /cart/checkout)
  cart:rl:read:{userId}       — TTL 1 мин,  max 60       (GET /cart — защита от polling)

Доп. constraints:
  cart_max_items_per_user        = 20   (HTTP 409 при попытке добавить 21-й box)
  cart_max_quantity_per_item     = min(20, box.quantityAvailable)
  cart_ttl_hours                 = 24   (sliding — обновляется на каждом write)
  cart_revalidation_cache_ttl    = 30s  (избегаем шторма gRPC к box-service)

Ownership: cart:{userId} — userId всегда из JWT subject. Запрос с другим userId в payload
  → 403. Нет admin endpoint для просмотра чужой корзины.
```

### 3.3 RabbitMQ, retry и DLQ

```yaml
RabbitMQ critical queues:
  - notifications, order.created, order.cancelled, payment.completed, partner.order.events

Rules:
  - Каждая критичная очередь должна иметь x-dead-letter-exchange=dlx.foodsave
  - Retry делается через отдельные retry queues with backoff 1s / 5s / 30s
  - Poison message никогда не теряется: после max retries уходит в DLQ
  - Consumer обязан быть idempotent, потому что redelivery допустим
```

### 3.4 Cluster-safe scheduled jobs

```
Все @Scheduled задачи в кластере обязаны использовать ShedLock или Quartz Clustered.
При 2+ репликах запуск без distributed lock запрещён, иначе будут дубли:
  - geo-push уведомления
  - sync с POS
  - автосоздание payout
```

### 3.5 Audit log table

```sql
CREATE TABLE audit_log (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    actor_user_id UUID,
    actor_role VARCHAR(50) NOT NULL,
    action VARCHAR(100) NOT NULL,
    resource_type VARCHAR(100),
    resource_id UUID,
    before_data JSONB,
    after_data JSONB,
    ip_address INET,
    user_agent TEXT,
    success BOOLEAN NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- Обязательные поля WHO/WHAT/WHEN для всех admin/partner critical actions.
```

---

## 4. ИЗОЛЯЦИЯ ДАННЫХ ПАРТНЁРОВ

**Это критически важный раздел — FoodSave агрегатор с десятками партнёров.**

### 4.1 Принцип Tenant Isolation

```java
// ОБЯЗАТЕЛЬНЫЙ паттерн в КАЖДОМ сервисе, работающем с partner_id
@Component
public class PartnerSecurityFilter {
    
    // Из JWT извлекаем partner_id
    public String getCurrentPartnerId(Authentication auth) {
        Jwt jwt = (Jwt) auth.getPrincipal();
        String partnerId = jwt.getClaimAsString("partner_id");
        if (partnerId == null) {
            throw new AccessDeniedException("JWT не содержит partner_id");
        }
        return partnerId;
    }
    
    // Проверка что запрашиваемый ресурс принадлежит текущему партнёру
    public void verifyPartnerOwnership(String resourcePartnerId, Authentication auth) {
        String jwtPartnerId = getCurrentPartnerId(auth);
        if (!jwtPartnerId.equals(resourcePartnerId)) {
            throw new AccessDeniedException("Нет доступа к данным другого партнёра");
        }
    }
}

// В репозиториях — ВСЕГДА фильтровать по partner_id
public interface MenuItemRepository extends JpaRepository<MenuItem, UUID> {
    
    // ПРАВИЛЬНО: всегда с partner_id
    Page<MenuItem> findByPartnerId(UUID partnerId, Pageable pageable);
    
    // НЕПРАВИЛЬНО: никогда не делать без partner_id
    // findAll() — ЗАПРЕЩЕНО в партнёрских эндпоинтах
    
    Optional<MenuItem> findByIdAndPartnerId(UUID id, UUID partnerId);
}

// В service layer
public MenuItemDto getMenuItem(UUID itemId, Authentication auth) {
    UUID partnerId = UUID.fromString(securityFilter.getCurrentPartnerId(auth));
    return menuItemRepository.findByIdAndPartnerId(itemId, partnerId)
        .map(mapper::toDto)
        .orElseThrow(() -> new NotFoundException("Позиция не найдена")); // 404, не 403
}
// ВАЖНО: возвращаем 404 (не 403) чтобы не раскрывать существование чужих ресурсов
```

### 4.2 PostgreSQL Row-Level Security

```sql
-- Дополнительный слой защиты на уровне БД
-- Применяется для таблиц с partner данными

ALTER TABLE menu_items ENABLE ROW LEVEL SECURITY;

CREATE POLICY partner_isolation_policy ON menu_items
    USING (partner_id = current_setting('app.current_partner_id')::UUID);

-- В Spring (установить перед каждым запросом):
-- SET LOCAL app.current_partner_id = '{partner_id}'
-- Это дополнительный слой, не замена application-level checks
```

---

## 5. ШИФРОВАНИЕ И ХРАНЕНИЕ СЕКРЕТОВ

### 5.1 POS Credentials

```java
// POS API ключи шифруются перед сохранением в БД
@Component
public class PosCredentialsEncryptor {
    // AES-256-GCM шифрование
    // Ключ хранится в K8s Secret / Vault (НЕ в коде)
    
    public String encrypt(String plaintext) {
        // AES/GCM/NoPadding
        // Random IV (12 bytes) → хранить вместе с ciphertext
        // Формат: base64(iv + ciphertext)
    }
    
    public String decrypt(String ciphertext) {
        // Reverse операция
    }
}

// В БД: partners.pos_credentials JSONB
// Формат: { "apiKey": "ENC:base64(iv+ciphertext)", "restaurantId": "12345" }
// НИКОГДА не логировать pos_credentials
```

### 5.2 Kubernetes Secrets (prod)

```yaml
# ЗАПРЕЩЕНО в коде, application.yml, docker-compose.yml (prod):
# - Пароли БД
# - JWT секреты
# - API ключи (Mobizon, FCM, платные tile/geocoding providers)
# - POS encryption key
# - Payment gateway secrets

# Все секреты ТОЛЬКО через:
apiVersion: v1
kind: Secret
metadata:
  name: foodsave-secrets
  namespace: foodsave-prod
type: Opaque
data:
  DB_PASSWORD: <base64>
  MOBIZON_API_KEY: <base64>
  FCM_SERVICE_ACCOUNT: <base64>
  PAYMENT_SECRET_KEY: <base64>
  POS_ENCRYPTION_KEY: <base64>

# В application.yml:
spring.datasource.password: ${DB_PASSWORD}
mobizon.api-key: ${MOBIZON_API_KEY}
```

### 5.3 Пароли пользователей

```
Алгоритм: BCrypt с cost factor 12
Используется: Spring Security PasswordEncoder

// НИКОГДА не хранить plain-text пароли
// НИКОГДА не логировать пароли
// При password reset — генерировать temp token (TTL 15 минут), не отправлять SMS с паролем
```

---

## 6. ТРАНСПОРТНАЯ БЕЗОПАСНОСТЬ

### 6.1 TLS конфигурация

```
Внешние: TLS 1.3 обязательно (1.2 разрешён для совместимости с iOS < 13)
         Cloudflare termination → HTTP внутри кластера (K8s namespace изоляция)
         
Внутренние gRPC: mTLS в production (взаимная аутентификация)
  - Cert-manager для выпуска сертификатов
  - Истечение: 90 дней + автоматическое обновление

HTTP → HTTPS redirect: принудительный на уровне Ingress
HSTS: Strict-Transport-Security: max-age=31536000; includeSubDomains

Cipher suites (только):
  TLS_AES_256_GCM_SHA384
  TLS_CHACHA20_POLY1305_SHA256
  TLS_AES_128_GCM_SHA256
```

### 6.2 Security Headers

```java
// В каждом Spring Boot сервисе
@Configuration
public class SecurityHeadersConfig {
    @Bean
    public WebMvcConfigurer securityHeaders() {
        return new WebMvcConfigurer() {
            @Override
            public void addInterceptors(InterceptorRegistry registry) {
                registry.addInterceptor(new HandlerInterceptor() {
                    @Override
                    public boolean preHandle(HttpServletRequest req, 
                                           HttpServletResponse res, Object handler) {
                        res.setHeader("X-Content-Type-Options", "nosniff");
                        res.setHeader("X-Frame-Options", "DENY");
                        res.setHeader("X-XSS-Protection", "1; mode=block");
                        res.setHeader("Referrer-Policy", "strict-origin-when-cross-origin");
                        res.setHeader("Content-Security-Policy", 
                            "default-src 'self'; frame-ancestors 'none'");
                        return true;
                    }
                });
            }
        };
    }
}
```

---

## 7. ПЛАТЁЖНАЯ БЕЗОПАСНОСТЬ (PCI DSS)

```
АБСОЛЮТНЫЕ ПРАВИЛА:

1. НЕ ХРАНИТЬ данные карт — ни в БД, ни в логах, ни в Redis
2. НЕ ЛОГИРОВАТЬ номера карт, CVV, expiry date
3. Хранить ТОЛЬКО: payment_id от шлюза, статус, amount
4. Модель сплита (актуальная):
   — Платёжный шлюз (PayBox.kz / CloudPayments) зачисляет ВСЮ сумму на счёт FoodSave
     (единый merchant — упрощает PCI-обязательства).
   — FoodSave логически делит сумму в БД (partner_ledger):
       platform_amount = total × commission_rate / 100   (наш доход)
       partner_amount  = total − platform_amount         (долг партнёру, CREDIT в ledger)
   — Партнёр получает свою долю через payout (банковский перевод по запросу или
     плановый 1/15 числа), а не моментально на свой счёт.

Webhook безопасность:
  - Верифицировать подпись (HMAC-SHA256 от шлюза)
  - Проверять IP whitelist шлюза
  - Идемпотентность: если payment_id уже обработан → вернуть 200 без повторной обработки
  - TTL обработки: хранить обработанные webhook ids в Redis (TTL 24 часа)

Возвраты:
  - Автоматический возврат при отмене заказа до pickup_window_end
  - Логировать: кто инициировал, сумма, причина (audit trail)
  - Не делать возврат если заказ COMPLETED
  - При refund → DEBIT в partner_ledger; если средства уже выплачены через payout —
    создаётся отрицательный остаток, новые payout блокируются до покрытия

Безопасность вывода средств (payouts):
  - Реквизиты партнёра (IBAN/БИН) — изменение требует повторного approval ADMIN
  - Hold T+3 дня после ORDER_COMPLETED перед тем как сумма попадёт в available balance
    (защита от refund/chargeback)
  - Один активный payout (REQUESTED/APPROVED) на партнёра
  - Ручное approval ADMIN, MFA обязательно для admin при approve > 500 000 ₸
  - Audit log: payout_id, admin_id, action, IP, timestamp, до/после суммы
  - Алерт SecOps при: rejected payout, отрицательный баланс партнёра, изменение реквизитов
  - Bank reconciliation: ежедневная сверка наших PAID payouts с банковской выпиской
```

---

## 8. ЗАЩИТА ОТ РАСПРОСТРАНЁННЫХ АТАК

### 8.1 SQL Injection

```java
// ПРАВИЛЬНО: JPA/Spring Data (все запросы параметризованы)
partnerRepository.findByIdAndPartnerId(id, partnerId);

// ПРАВИЛЬНО: JPQL с параметрами
@Query("SELECT p FROM Partner p WHERE p.city.id = :cityId AND p.status = :status")
List<Partner> findByCityAndStatus(@Param("cityId") UUID cityId, 
                                   @Param("status") PartnerStatus status);

// ЗАПРЕЩЕНО: конкатенация строк в запросах
// entityManager.createNativeQuery("SELECT * FROM partners WHERE city_id = '" + cityId + "'");

// PostGIS запросы — ТОЛЬКО через Spring Data JPA с @Query и параметрами
```

### 8.2 Mass Assignment (Over-posting)

```java
// НИКОГДА не принимать entity напрямую
// Всегда использовать DTO с явными полями

// ЗАПРЕЩЕНО:
@PostMapping("/partners")
public Partner create(@RequestBody Partner partner) { ... } // принимает entity

// ПРАВИЛЬНО:
@PostMapping("/partners")
public PartnerDto create(@RequestBody @Valid CreatePartnerRequest request) {
    // Маппер явно указывает какие поля принимаются
    Partner partner = mapper.fromRequest(request);
    ...
}

// CreatePartnerRequest содержит ТОЛЬКО поля которые партнёр может установить
// НЕ включает: id, status, commissionRate, isActive (их устанавливает система)
public record CreatePartnerRequest(
    @NotBlank @Size(max=255) String name,
    @NotBlank String cityId,
    @NotBlank String address
    // НЕТ: id, status, commissionRate
) {}
```

### 8.3 XML / JSON Injection

```java
// Настройка Jackson — запретить полиморфизм по умолчанию
@Configuration
public class JacksonConfig {
    @Bean
    public Jackson2ObjectMapperBuilderCustomizer customizer() {
        return builder -> builder
            .featuresToDisable(
                MapperFeature.DEFAULT_VIEW_INCLUSION,
                DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES  // не падать на лишние поля
            )
            .serializationInclusion(JsonInclude.Include.NON_NULL);
    }
}
```

### 8.4 File Upload Security

```java
// file-service валидация
@Component
public class FileValidator {
    private static final List<String> ALLOWED_CONTENT_TYPES = 
        List.of("image/jpeg", "image/png", "image/webp");
    private static final long MAX_FILE_SIZE = 10 * 1024 * 1024; // 10MB
    
    public void validate(MultipartFile file) {
        // 1. Проверить Content-Type header
        if (!ALLOWED_CONTENT_TYPES.contains(file.getContentType())) {
            throw new InvalidFileTypeException("Разрешены только JPEG, PNG, WEBP");
        }
        
        // 2. Проверить размер
        if (file.getSize() > MAX_FILE_SIZE) {
            throw new FileTooLargeException("Максимальный размер файла: 10MB");
        }
        
        // 3. Проверить magic bytes (не доверять только Content-Type)
        byte[] header = Arrays.copyOf(file.getBytes(), 8);
        if (!isValidImageMagicBytes(header)) {
            throw new InvalidFileException("Файл не является изображением");
        }
        
        // 4. Генерировать новое имя файла (не использовать оригинальное — path traversal)
        // Имя файла: UUID + расширение (.webp после конвертации)
    }
}
```

---

## 9. AUDIT LOG

```java
// Все ADMIN действия логируются обязательно
@Component
@Aspect
public class AuditLogAspect {
    private final AuditLogRepository auditLogRepository;
    
    @Around("@annotation(Auditable)")
    public Object auditLog(ProceedingJoinPoint joinPoint, Auditable auditable) throws Throwable {
        // Записать: userId, userRole, action, resourceType, resourceId,
        //           ip_address, timestamp, request_body (без секретов)
        AuditLog log = AuditLog.builder()
            .userId(SecurityUtils.getCurrentUserId())
            .userRole(SecurityUtils.getCurrentUserRole())
            .action(auditable.action())
            .ipAddress(RequestUtils.getClientIp())
            .occurredAt(Instant.now())
            .build();
        try {
            Object result = joinPoint.proceed();
            log.setSuccess(true);
            return result;
        } catch (Exception e) {
            log.setSuccess(false);
            log.setErrorMessage(e.getMessage());
            throw e;
        } finally {
            auditLogRepository.save(log);
        }
    }
}

// Применяется к:
@Auditable(action = "PARTNER_APPROVED")
public void approvePartner(UUID partnerId, Authentication auth) { ... }

@Auditable(action = "COMMISSION_CHANGED")
public void updateGlobalCommission(BigDecimal newRate, Authentication auth) { ... }

@Auditable(action = "PROMO_CREATED")
public void createPromoCode(CreatePromoRequest request, Authentication auth) { ... }
```

---

## 10. GDPR / ЗАКОН О ПЕРСОНАЛЬНЫХ ДАННЫХ РК

```
Право на удаление данных:
  DELETE /api/v1/users/me → soft delete пользователя
  
  Что удаляется:
    - Имя, телефон, email → заменить на "[DELETED]"
    - Аватар → удалить из MinIO
    - Адреса доставки → удалить
    - Активный refresh token → отозвать в Keycloak
    
  Что НЕ удаляется (бизнес-требования):
    - История заказов (с анонимизированным customer_id)
    - Финансовые транзакции (налоговые требования)
    - Audit logs

Хранение данных:
  Персональные данные: не дольше необходимого
  Logs: 90 дней (без персональных данных в логах)
  Платёжные данные: только payment_id (не карточные данные)
  
Согласие на рекламу:
  Хранить consent: userId + timestamp + channel + version_of_terms
  При отзыве → немедленно исключить из рекламных кампаний (advertising-service)
```

---

## 11. МОНИТОРИНГ И АЛЕРТИНГ

### 11.1 Стек

```
Метрики:    Prometheus (scraping) + Grafana (визуализация)
Логи:       ELK Stack (Elasticsearch + Logstash + Kibana)
Трейсинг:   OpenTelemetry → Jaeger
Алертинг:   Alertmanager → Telegram (prod) / Slack (dev)
Uptime:     UptimeRobot — публичный статус-пейдж
```

### 11.2 Spring Boot Actuator

```yaml
# application.yml
management:
  endpoints:
    web:
      exposure:
        include: health, info, prometheus, metrics
  endpoint:
    health:
      show-details: when-authorized   # Детали только для ADMIN
  metrics:
    tags:
      service: ${spring.application.name}
      env: ${SPRING_PROFILES_ACTIVE}
```

### 11.3 Graceful shutdown и draining

```
Kubernetes lifecycle hooks обязательны:
  - preStop hook: останавливает intake новых HTTP/gRPC запросов и consumer polling
  - terminationGracePeriodSeconds: 30-60 секунд минимум для дренажа in-flight операций
  - readiness probe должна падать до SIGTERM, чтобы Gateway перестал слать traffic
  - WebSocket connections завершаются корректно, без обрыва заказа или подтверждения оплаты
```

### 11.4 Account takeover protection

```
Обязательные security events:
  - смена телефона
  - смена email
  - смена пароля
  - добавление/удаление MFA метода
  - logout from all devices
  - anomalous login from new device / new country / high-risk IP

При срабатывании:
  - немедленный alert пользователю и админу
  - token/session revocation в Keycloak
  - step-up verification перед продолжением критичных операций
```

### 11.5 Бизнес-метрики в Grafana

```
Prometheus должен собирать не только техметрики, но и продуктовые счётчики:
  boxes_sold_total
  revenue_kzt_total
  active_partners_count
  box_fill_rate
  order_confirm_latency_seconds
  refund_rate
  dispute_open_total
  partner_accept_timeout_total
  notification_delivery_success_rate
```

### 11.6 Кастомные метрики

```java
// Бизнес-метрики через Micrometer
@Component
public class BusinessMetrics {
    private final MeterRegistry meterRegistry;
    private final Counter ordersCreated;
    private final Counter ordersFailed;
    private final Timer orderProcessingTime;
    
    public BusinessMetrics(MeterRegistry registry) {
        this.ordersCreated = Counter.builder("orders.created.total")
            .description("Количество созданных заказов")
            .register(registry);
        this.ordersFailed = Counter.builder("orders.failed.total")
            .description("Количество неудачных заказов")
            .register(registry);
        this.orderProcessingTime = Timer.builder("orders.processing.duration")
            .description("Время обработки заказа")
            .register(registry);
    }
}
```

### 11.7 Алерты (обязательные)

```yaml
# Alertmanager rules
groups:
  - name: foodsave.critical
    rules:
      - alert: HighErrorRate
        expr: rate(http_server_requests_seconds_count{status=~"5.."}[5m]) > 0.05
        for: 2m
        labels: { severity: critical }
        annotations:
          summary: "Высокий % ошибок: {{ $value }}"
          
      - alert: HighLatency
        expr: histogram_quantile(0.95, http_server_requests_seconds_bucket) > 0.5
        for: 5m
        labels: { severity: warning }
        annotations:
          summary: "p95 latency > 500ms"
          
      - alert: PaymentServiceDown
        expr: up{job="payment-service"} == 0
        for: 1m
        labels: { severity: critical }
        
      - alert: RabbitMQQueueDepth
        expr: rabbitmq_queue_messages_ready > 1000
        for: 5m
        labels: { severity: warning }
        annotations:
          summary: "Очередь RabbitMQ {{ $labels.queue }} накапливается"
          
      - alert: KeycloakDown
        expr: up{job="keycloak"} == 0
        for: 1m
        labels: { severity: critical }
        annotations:
          summary: "Keycloak недоступен — авторизация нарушена"
```

### 11.8 Structured Logging

```java
// Логирование через SLF4J + JSON формат для ELK
// ЗАПРЕЩЕНО логировать: пароли, токены, OTP, номера карт, pos_credentials

@Slf4j
@Service
public class OrderService {
    
    public OrderDto createOrder(CreateOrderRequest req, String userId) {
        // Добавить контекст в MDC
        MDC.put("userId", userId);
        MDC.put("partnerId", req.getPartnerId());
        
        log.info("Creating order", 
            kv("boxId", req.getBoxId()),
            kv("quantity", req.getQuantity()),
            kv("amount", req.getAmount())
            // НЕ логировать: payment card data, promo codes
        );
        
        // ...
        
        log.info("Order created successfully", kv("orderId", order.getId()));
        MDC.clear();
    }
}
```

---

## 12. DevOps И CI/CD

### 12.1 GitHub Actions Pipeline

```yaml
# .github/workflows/ci.yml
name: CI Pipeline
on:
  push:
    branches: [main, develop]
  pull_request:
    branches: [main]

jobs:
  security-check:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - name: OWASP Dependency Check
        run: ./gradlew dependencyCheckAnalyze
        # При HIGH/CRITICAL CVE — pipeline падает
      - name: Secret Scanning
        uses: trufflesecurity/trufflehog@main
        # Сканирование на случайные секреты в коде

  build-and-test:
    runs-on: ubuntu-latest
    strategy:
      matrix:
        service: [auth-service, user-service, partner-service, order-service, 
                  payment-service, box-service, notification-service, geo-service,
                  commission-service, loyalty-service, review-service, 
                  analytics-service, advertising-service, file-service]
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with: { java-version: '21', distribution: 'temurin' }
      - name: Build & Unit Tests
        run: ./gradlew :services:${{ matrix.service }}:clean :services:${{ matrix.service }}:build
      - name: Integration Tests
        run: ./gradlew :services:${{ matrix.service }}:integrationTest
      - name: Coverage Check
        run: ./gradlew :services:${{ matrix.service }}:jacocoTestCoverageVerification
        # Минимальное покрытие для критических сервисов: 80%

  docker-build:
    needs: build-and-test
    runs-on: ubuntu-latest
    if: github.ref == 'refs/heads/main'
    steps:
      - name: Build Docker Image
        run: docker build -t ghcr.io/foodsave/${{ matrix.service }}:${{ github.sha }} .
      - name: Trivy Security Scan
        uses: aquasecurity/trivy-action@master
        with:
          image-ref: ghcr.io/foodsave/${{ matrix.service }}:${{ github.sha }}
          exit-code: 1
          severity: CRITICAL,HIGH
      - name: Push Image
        run: docker push ghcr.io/foodsave/${{ matrix.service }}:${{ github.sha }}
```

### 12.2 ArgoCD GitOps

```
Репозиторий: foodsave-backend (monorepo)
K8s манифесты: k8s/overlays/{dev,staging,prod}/

Деплой pipeline:
  1. Merge в main → GitHub Actions → Docker image + SHA tag → Push к GHCR
  2. GitHub Actions → обновить image tag в k8s/overlays/staging/kustomization.yaml
  3. ArgoCD обнаруживает изменение → деплой в staging автоматически
  4. Ручное одобрение (CTO) → ArgoCD деплой в prod

Rollback:
  argocd app rollback foodsave-prod --revision <previous-sha>
  
Blue/Green для критических сервисов (order, payment):
  Canary: 10% трафик → 50% → 100% (при отсутствии ошибок)
```

### 12.3 K8s конфигурация (prod standards)

```yaml
# Стандартный Deployment для каждого сервиса
apiVersion: apps/v1
kind: Deployment
spec:
  replicas: 2             # Минимум 2 для HA
  strategy:
    type: RollingUpdate
    rollingUpdate:
      maxSurge: 1
      maxUnavailable: 0   # Zero-downtime deploy
  template:
    spec:
      containers:
        - name: service
          resources:
            requests:
              memory: "256Mi"
              cpu: "100m"
            limits:
              memory: "512Mi"
              cpu: "500m"
          livenessProbe:
            httpGet:
              path: /actuator/health/liveness
              port: 8080
            initialDelaySeconds: 30
            periodSeconds: 10
          readinessProbe:
            httpGet:
              path: /actuator/health/readiness
              port: 8080
            initialDelaySeconds: 20
            periodSeconds: 5
          env:
            - name: DB_PASSWORD
              valueFrom:
                secretKeyRef:
                  name: foodsave-secrets
                  key: DB_PASSWORD
          securityContext:
            runAsNonRoot: true     # Не запускать как root
            runAsUser: 1000
            readOnlyRootFilesystem: true
            allowPrivilegeEscalation: false
```

### 12.4 Network Policies (K8s)

```yaml
# Изоляция: только разрешённые соединения
apiVersion: networking.k8s.io/v1
kind: NetworkPolicy
metadata:
  name: order-service-policy
spec:
  podSelector:
    matchLabels:
      app: order-service
  ingress:
    - from:
        - podSelector:
            matchLabels:
              app: api-gateway   # Только от gateway
      ports:
        - port: 8080
    - from:
        - podSelector:
            matchLabels:
              role: grpc-client  # gRPC от внутренних сервисов
      ports:
        - port: 9087
  egress:
    - to:
        - podSelector:
            matchLabels:
              app: postgres
      ports:
        - port: 5432
    - to:
        - podSelector:
            matchLabels:
              app: rabbitmq
      ports:
        - port: 5672
```

---

## 13. СТАНДАРТЫ КОДА И QUALITY GATES

### 13.1 Обязательные проверки в PR

```
Перед merge в main — ВСЕ должны быть зелёными:
  □ Компиляция без ошибок и warnings
  □ Unit тесты: 0 failures
  □ Integration тесты: 0 failures  
  □ Coverage: ≥ 80% для сервисов в приоритете 1
  □ OWASP Dependency Check: 0 Critical CVE
  □ Secret Scan: 0 секретов в коде
  □ Checkstyle / SpotBugs: 0 ошибок
  □ Docker image Trivy scan: 0 Critical/High
```

### 13.2 Checkstyle конфигурация

```xml
<!-- checkstyle.xml — обязательные правила -->
<module name="Checker">
  <module name="TreeWalker">
    <!-- Запретить System.out.println в production коде -->
    <module name="RegexpSinglelineJava">
      <property name="format" value="System\.out\.println"/>
      <property name="message" value="Используйте Logger вместо System.out.println"/>
    </module>
    
    <!-- Запретить TODO без issue номера -->
    <module name="TodoComment">
      <property name="format" value="TODO(?!.*(#\d+|JIRA-\d+))"/>
    </module>
    
    <!-- Обязательные Javadoc для public методов в service слое -->
    <module name="MissingJavadocMethod">
      <property name="scope" value="public"/>
      <property name="allowMissingPropertyJavadoc" value="true"/>
    </module>
  </module>
</module>
```

### 13.3 OpenAPI обязательные аннотации

```java
// КАЖДЫЙ REST controller должен быть задокументирован
@RestController
@RequestMapping("/api/v1/orders")
@Tag(name = "Orders", description = "Управление заказами")
public class OrderController {
    
    @PostMapping
    @Operation(
        summary = "Создать заказ",
        description = "Создаёт новый заказ на бокс. Атомарно резервирует остаток.",
        security = @SecurityRequirement(name = "bearerAuth")
    )
    @ApiResponses({
        @ApiResponse(responseCode = "201", description = "Заказ создан",
            content = @Content(schema = @Schema(implementation = OrderDto.class))),
        @ApiResponse(responseCode = "400", description = "Невалидный запрос"),
        @ApiResponse(responseCode = "409", description = "Недостаточно остатков бокса"),
        @ApiResponse(responseCode = "401", description = "Требуется авторизация")
    })
    public ResponseEntity<OrderDto> createOrder(@RequestBody @Valid CreateOrderRequest req,
                                                 Authentication auth) { ... }
}
```

### 13.4 Error Handling стандарт

```java
// Единый формат ошибок для ВСЕХ сервисов
public record ErrorResponse(
    String errorCode,      // "ORDER_NOT_FOUND", "BOX_OUT_OF_STOCK"
    String message,        // Человекочитаемое (по locale)
    String traceId,        // Из OpenTelemetry MDC
    Instant timestamp
) {}

// Global Exception Handler
@ControllerAdvice
public class GlobalExceptionHandler {
    
    @ExceptionHandler(NotFoundException.class)
    public ResponseEntity<ErrorResponse> handleNotFound(NotFoundException ex) {
        return ResponseEntity.status(404).body(new ErrorResponse(
            ex.getErrorCode(), ex.getMessage(), MDC.get("traceId"), Instant.now()
        ));
    }
    
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ErrorResponse> handleAccessDenied(AccessDeniedException ex) {
        // НЕ раскрывать детали — только общее сообщение
        return ResponseEntity.status(403).body(new ErrorResponse(
            "ACCESS_DENIED", "Нет доступа", MDC.get("traceId"), Instant.now()
        ));
    }
    
    // Validation errors
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidation(MethodArgumentNotValidException ex) {
        String message = ex.getBindingResult().getFieldErrors()
            .stream().map(e -> e.getField() + ": " + e.getDefaultMessage())
            .collect(Collectors.joining(", "));
        return ResponseEntity.status(400).body(new ErrorResponse(
            "VALIDATION_ERROR", message, MDC.get("traceId"), Instant.now()
        ));
    }
}
```

---

## 14. BACKUP И DISASTER RECOVERY

```
PostgreSQL:
  Тип: pg_dump + WAL archiving
  Частота: ежедневный full backup, непрерывный WAL
  Хранение: MinIO (self-hosted) + опционально внешнее S3
  Retention: 30 дней
  RTO (Recovery Time Objective): < 1 час
  RPO (Recovery Point Objective): < 15 минут (WAL archiving)
  
  Тестирование восстановления: ежемесячно (restore в dev environment)

Redis:
  RDB snapshots каждые 15 минут
  AOF (Append Only File) включён
  
RabbitMQ:
  Durable queues и exchanges (сохраняются при перезапуске)
  
K8s:
  Velero для backup K8s ресурсов и Persistent Volumes
  Частота: ежедневно
  Хранение: 14 дней

MinIO (файлы партнёров):
  Versioning включён
  Replication на второй node (если multi-node setup)
```

---

## 15. ЧЕКЛИСТ БЕЗОПАСНОСТИ (PRE-LAUNCH)

```
Перед Production деплоем обязательно проверить:

Аутентификация и авторизация:
  □ Все эндпоинты требуют авторизацию (нет публичных без @permitAll явно)
  □ Admin эндпоинты недоступны с ролью CUSTOMER/PARTNER
  □ Partner A не может получить данные Partner B (изоляция проверена)
  □ OTP rate limiting работает (3 попытки/5 минут)
  □ MFA обязательна для Admin Panel (TOTP проверена)
  □ JWT истекает через 15 минут (проверить в Keycloak)

Шифрование и секреты:
  □ Нет секретов в репозитории (git log + trufflehog scan)
  □ Все секреты в K8s Secrets
  □ POS credentials зашифрованы в БД (AES-256)
  □ TLS 1.3 на всех внешних эндпоинтах

Данные:
  □ Нет логирования паролей/токенов/OTP/карточных данных
  □ Платёжные данные не хранятся (только payment_id от шлюза)
  □ GDPR delete работает корректно
  □ Row-level isolation партнёров работает

Инфраструктура:
  □ OWASP ZAP: 0 Critical уязвимостей
  □ Dependency Check: 0 Critical CVE
  □ Trivy Docker scan: 0 Critical/High
  □ Network Policies в K8s настроены
  □ Контейнеры не запускаются как root
  □ Alerting настроен (Telegram для критических алертов)
  □ Backup PostgreSQL протестирован (restore прошёл успешно)

Нагрузка:
  □ Gatling: 1000 req/sec → p95 < 200ms (GET /boxes)
  □ K8s HPA настроен (min 2, scale at CPU 70%)
  □ Circuit breakers настроены для всех внешних зависимостей
```

---

## 13. FOODSAVE PRO — RBAC / SESSIONS / STEP-UP AUTH

### 13.1 Authorization matrix (capabilities)

Capabilities возвращаются в `GET /api/v1/me`. Frontend скрывает кнопки по capabilities,
**backend всё равно валидирует через `@PreAuthorize`** (defence in depth).

| capability | OWNER | MANAGER | STAFF | ADMIN | SUPER_ADMIN |
|---|---|---|---|---|---|
| canManageStaff | ✅ | — | — | — | — |
| canEditMenu / canEditBoxes | ✅ | ✅ | — | — | — |
| canValidateOrderCode | ✅ | ✅ | ✅ | — | — |
| canViewFinances / canRequestPayout / canEditPayoutAccount | ✅ | — | — | — | — |
| canViewPartnerAnalytics | ✅ | ✅ | — | view-all | view-all |
| canApprovePartners (registration moderation) | — | — | — | ✅ | ✅ |
| canApprovePayouts ≤ 500 000 ₸ | — | — | — | ✅ | ✅ |
| canApprovePayouts > 500 000 ₸ | — | — | — | — | ✅ (step-up) |
| canEditGlobalCommission | — | — | — | — | ✅ (step-up) |
| canEditAdminUsers | — | — | — | — | ✅ |
| canRevokeAllSessions | — | — | — | own | all (step-up) |
| canViewAuditLog | own (limited) | own | — | filtered | full |
| canExportData | own | — | — | ✅ | ✅ |
| canManageFeatureFlags | — | — | — | — | ✅ |

### 13.2 Session management

```sql
CREATE TABLE users.user_sessions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL,
    keycloak_session_id VARCHAR(64),         -- для cross-referencing с Keycloak revocation
    device_name VARCHAR(255),
    device_os VARCHAR(64),
    app_version VARCHAR(32),
    app_context VARCHAR(16) NOT NULL,        -- CUSTOMER | PARTNER_PRO | ADMIN
    ip_address INET,
    user_agent TEXT,
    last_seen_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    revoked_at TIMESTAMPTZ
);
CREATE INDEX idx_user_sessions_active ON users.user_sessions (user_id) WHERE revoked_at IS NULL;
```

Правила:
- **Session TTL**: ADMIN/SUPER_ADMIN 30 мин (idle), PARTNER 24ч sliding, CUSTOMER 30 дней refresh
- **Last-seen update** на каждом authenticated request (асинхронно, не блокирует)
- **Alert через notification-service** при login с новой страны / IP / device для admin
- **Wipe-on-loss**: `POST /api/v1/me/logout-all-devices` → массовый revoke + Keycloak logout
- **Admin-level revoke**: SUPER_ADMIN может revoke сессии другого admin'а

### 13.3 Step-up authentication

```java
// Для critical actions требуется свежий re-auth (даже если access token валиден).
//
// Endpoint:
//   POST /api/v1/auth/step-up { purpose: "PAYOUT_APPROVE", amount?: 800000 }
//   → проверка OTP / biometric / TOTP → возвращает elevated JWT
//     с claim "elevated_purpose" + "elevated_until" (TTL 5 мин)
//
// Backend middleware проверяет: для endpoints помеченных @RequiresStepUp
//   JWT должен иметь elevated_purpose совпадающий с required + elevated_until > now
//
// Required step-up для:
//   POST /api/v1/admin/payouts/{id}/approve   (если amount > 500_000)
//   PUT  /api/v1/admin/commissions/global
//   POST /api/v1/admin/users/{id}/revoke-all
//   POST /api/v1/partners/me/payout-account/update
//   DELETE /api/v1/me   (GDPR)
```

### 13.4 Audit log стандарт (расширение)

Каждое critical-действие пишется в локальный `audit_log` сервиса. Cross-service search
агрегируется через `analytics-service` (read replica from each schema's audit_log).

**Обязательные actions для audit**:
- Все changes в `partner.status` (approve/reject/suspend)
- Все payout actions (request/approve/reject/pay)
- Все changes в commission (global + override)
- Все revoke-sessions actions
- Все changes в payout-account (партнёром или admin)
- Все step-up auth events (success + failure)
- Все feature flag toggles
- Все promocodes activate/deactivate
- Все advertising campaigns activate/pause
- GDPR data exports + deletes

### 13.5 In-app inbox — обязательная инфраструктура

```sql
CREATE TABLE analytics.admin_inbox (
    id UUID PRIMARY KEY,
    event_type VARCHAR(64) NOT NULL,
    severity VARCHAR(16) NOT NULL,
    resource_type VARCHAR(64),
    resource_id UUID,
    title VARCHAR(255) NOT NULL,
    body TEXT,
    assigned_to UUID,
    status VARCHAR(16) NOT NULL DEFAULT 'OPEN',
    resolved_by UUID,
    resolved_at TIMESTAMPTZ,
    metadata JSONB,                        -- произвольные доп. данные для quick action
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
```

Источники событий (через RabbitMQ listeners):
- `partner.registered` → PARTNER_PENDING_MODERATION (severity INFO)
- `payout.requested` → PAYOUT_REQUESTED (severity INFO, > 500k → WARNING)
- `security.login.suspicious` → SECURITY_ALERT (CRITICAL)
- `security.fraud.signal` → FRAUD_SIGNAL (CRITICAL)
- `dispute.opened` → DISPUTE_OPEN (WARNING)
- `partner.sla.breach` → SLA_BREACH (WARNING)

---

## ДОПОЛНЕНИЕ — БЕЗОПАСНОСТЬ НОВЫХ КОНТУРОВ (новый ТЗ)

> Добавлено вместе с Фазой 3 (`02_PHASES_AND_SPRINTS.md`). Расширяет модель угроз
> на support-service, automation engine, roles/permissions и fraud monitoring.

### N.1 Модель угроз — новые строки

| Угроза | Риск | Митигация |
|--------|------|-----------|
| Абуз refund/dispute (массовые ложные возвраты) | Высокий | Один OPEN dispute на заказ (UNIQUE), eligibility-guard (только по своему COMPLETED/CANCELLED заказу), refund-rate в fraud-score, evidence-фото ≤ 3 |
| Двойной возврат средств | Критический | Idempotency по refund_request_id; ledger REFUND_DEBIT UNIQUE (related_order_id, entry_type); state-machine запрещает повторный Approve |
| Утечка internal-комментариев модерации клиенту | Средний | Жёсткий флаг `internal=true` на ticket_messages; API клиента НИКОГДА не отдаёт internal-сообщения |
| Опасное automation-правило (массовый блок/рассылка) | Высокий | Dry-run preview обязателен; каждое execution → audit_log; rate-cap на action; пороги меняет только SUPER_ADMIN |
| Эскалация прав через roles/permissions | Критический | Super Admin-столбец нельзя ограничить; изменение прав требует step-up + пишет audit_log с diff; нельзя менять собственную роль |
| Обход app-level permission через прямой вызов сервиса | Высокий | Проверка прав в shared-security на каждом admin-endpoint, не только в gateway |
| Ложные срабатывания fraud (false positive → блок невиновного) | Средний | Block-action требует обязательный комментарий + лог решения; история решений для калибровки порогов |

### N.2 Стандарты support / refund

```
- refund_requests: явная state-machine, переходы только вперёд; Approve/Reject — терминальны до Refunded/Closed.
- SLA: created_at + порог (конфиг) → breach-флаг; вычисляется на чтении, не cron.
- Денежный возврат — ТОЛЬКО через payment.processRefund (gRPC). support-service сам деньги не двигает.
- Возврат бонусов — событие в loyalty (Bonus Credit (refund)), не прямая запись.
- evidence-фото — через file-service (валидация content-type, лимит 3), хранятся object-key, не URL клиента.
```

### N.3 Стандарты automation / roles / fraud

```
- automation_rules: trigger/condition/action как JSON, но action-типы — закрытый enum (push|task|risk_flag|status_change).
- Dry-run обязателен перед активацией; activation и каждое execution → audit_log.
- roles/permissions: матрица role × permission-group; SUPER_ADMIN не ограничивается.
- audit_log (shared-domain AuditLog) — обязателен на КАЖДУЮ admin-мутацию: actor, action,
  resource, before/after (JSONB), ip, ua, success. Журнал immutable (только insert).
- fraud thresholds — конфигурируемы (SUPER_ADMIN); срабатывание создаёт fraud_signal + admin-inbox item,
  блокировка — отдельное ручное действие с обязательным комментарием.
```
