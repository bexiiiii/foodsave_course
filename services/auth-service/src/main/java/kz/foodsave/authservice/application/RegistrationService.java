package kz.foodsave.authservice.application;

import kz.foodsave.authservice.api.dto.OtpDtos;
import kz.foodsave.authservice.config.AuthProperties;
import kz.foodsave.authservice.infrastructure.ResendEmailSender;
import kz.foodsave.shared.domain.exception.ConflictException;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import org.keycloak.representations.idm.UserRepresentation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;

/**
 * Регистрация покупателя по email с паролем и подтверждением кодом,
 * плюс восстановление пароля тем же кодом.
 *
 * <p>Аккаунт создаётся сразу, но выключенным: пароль хранится в Keycloak,
 * а не в Redis, и до подтверждения кода войти нельзя. Повторная регистрация
 * на тот же неподтверждённый email не считается конфликтом — человек просто
 * не дошёл до письма, обновляем анкету и шлём код заново.</p>
 *
 * <p>Ключи Redis:
 * <pre>
 *   foodsave:reg:code:{email}       код подтверждения      TTL = otp.ttl
 *   foodsave:reg:cooldown:{email}   пауза между письмами   TTL = resendInterval
 *   foodsave:reg:attempts:{email}   счётчик за окно        TTL = otp.rateLimitWindow
 *   foodsave:pwd:*                  то же для сброса пароля
 * </pre>
 */
@Service
public class RegistrationService {

    private static final Logger log = LoggerFactory.getLogger(RegistrationService.class);
    private static final SecureRandom RNG = new SecureRandom();

    /** Пауза между письмами. Столько же уходит клиенту в retryAfterSeconds. */
    private static final Duration RESEND_INTERVAL = Duration.ofSeconds(60);
    /** Неверных вводов на один код; после этого код сгорает и нужен новый. */
    private static final int MAX_WRONG_CODES = 5;
    /** Сколько раз после подтверждения принимаем повтор того же кода (приложение шлёт 2–6). */
    private static final int MAX_CONFIRM_REPLAYS = 10;

    private final StringRedisTemplate redis;
    private final ResendEmailSender email;
    private final KeycloakTokenService keycloak;
    private final AuthProperties props;
    private final kz.foodsave.authservice.grpc.UserProvisioningClient profiles;

    public RegistrationService(StringRedisTemplate redis,
                               ResendEmailSender email,
                               KeycloakTokenService keycloak,
                               AuthProperties props,
                               kz.foodsave.authservice.grpc.UserProvisioningClient profiles) {
        this.redis = redis;
        this.email = email;
        this.keycloak = keycloak;
        this.props = props;
        this.profiles = profiles;
    }

    public int resendIntervalSeconds() {
        return (int) RESEND_INTERVAL.toSeconds();
    }

    // ────────────────────────── регистрация ──────────────────────────

    /** @return сколько секунд ждать до следующего письма */
    public int startRegistration(String rawEmail, String password, String firstName,
                                 String lastName, String phone, String locale) {
        String address = normalize(rawEmail);
        requirePhoneFree(phone, address);

        Optional<UserRepresentation> existing = keycloak.findByEmail(address);
        if (existing.isPresent()) {
            UserRepresentation user = existing.get();
            if (Boolean.TRUE.equals(user.isEnabled()) && Boolean.TRUE.equals(user.isEmailVerified())) {
                throw new ConflictException("Пользователь с таким email уже зарегистрирован");
            }
            keycloak.updatePendingProfile(user.getId(), password, firstName, lastName, phone, locale);
        } else {
            keycloak.createPendingUser(address, password, firstName, lastName, phone, locale);
        }

        issueCode("reg", address, locale);
        // Keycloak с включённым User Profile выбрасывает unmanaged-атрибуты при update,
        // поэтому телефон до подтверждения держим рядом с кодом, а не в аккаунте.
        redis.opsForValue().set(phoneKey(address), phone == null ? "" : phone, props.otp().ttl());
        return resendIntervalSeconds();
    }

    public int resendRegistrationCode(String rawEmail, String locale) {
        String address = normalize(rawEmail);
        UserRepresentation user = keycloak.findByEmail(address)
                .orElseThrow(() -> new FoodSaveException("NOT_REGISTERED", "Заявка на регистрацию не найдена"));
        if (Boolean.TRUE.equals(user.isEmailVerified())) {
            throw new ConflictException("Email уже подтверждён");
        }
        issueCode("reg", address, locale);
        return resendIntervalSeconds();
    }

    /**
     * Подтверждение кода: в ответе всегда токены, отдельный вход не нужен.
     *
     * <p>С паролем — обычный password-grant. Без пароля (так шлёт мобильное приложение:
     * только email и код) — token exchange в {@code issueTokensForUserId}; пароль,
     * выбранный человеком при регистрации, он не трогает. Раньше без пароля уходил
     * пустой 204, приложение ждало токены и показывало ошибку на верный код.</p>
     */
    public OtpDtos.TokenResponse confirmRegistration(String rawEmail, String code, String password) {
        String address = normalize(rawEmail);
        String confirmedKey = "foodsave:reg:confirmed:" + address;
        boolean consumed;
        try {
            consumed = consumeCode("reg", address, code);
        } catch (FoodSaveException e) {
            // Приложение шлёт подтверждение по два-три раза подряд. Первый запрос
            // активирует аккаунт и гасит код, остальные раньше получали «код истёк»,
            // и человек видел ошибку, хотя аккаунт уже создан. Тот же код в течение
            // 10 минут после подтверждения — это повтор, отвечаем успехом.
            String confirmedCode = redis.opsForValue().get(confirmedKey);
            if ("CODE_EXPIRED".equals(e.getCode()) && confirmedCode != null) {
                // Повтор выдаёт токены, поэтому его нельзя оставлять без счётчика: иначе
                // 10 минут после чужой регистрации код можно перебирать. Считаем каждый
                // повтор ДО сравнения (атомарный INCR); лимит исчерпан — повторов больше нет.
                String replaysKey = "foodsave:reg:confirmed-tries:" + address;
                Long replays = redis.opsForValue().increment(replaysKey);
                if (replays != null && replays == 1L) redis.expire(replaysKey, java.time.Duration.ofMinutes(10));
                if (replays != null && replays > MAX_CONFIRM_REPLAYS) {
                    redis.delete(confirmedKey);
                    throw e;
                }
            }
            if ("CODE_EXPIRED".equals(e.getCode()) && confirmedCode != null
                    && confirmedCode.equals(normalizeCode(code))) {
                log.info("Registration re-confirmed (duplicate request) for {}", mask(address));
                UserRepresentation again = keycloak.findByEmail(address)
                        .orElseThrow(() -> new FoodSaveException("NOT_REGISTERED", "Заявка на регистрацию не найдена"));
                return tokensFor(again, password);
            }
            throw e;
        }
        if (!consumed) {
            throw new FoodSaveException("CODE_INVALID", "Неверный код");
        }
        redis.opsForValue().set(confirmedKey, normalizeCode(code), java.time.Duration.ofMinutes(10));
        redis.delete("foodsave:reg:confirmed-tries:" + address);
        UserRepresentation user = keycloak.findByEmail(address)
                .orElseThrow(() -> new FoodSaveException("NOT_REGISTERED", "Заявка на регистрацию не найдена"));
        keycloak.activateUser(user.getId());
        // Профиль в user-service — иначе «Личная информация» и настройки отдают 404.
        UserRepresentation full = keycloak.fullUser(user.getId());
        String phone = redis.opsForValue().get(phoneKey(address));
        if (phone == null || phone.isBlank()) phone = phoneAttribute(full);
        boolean provisioned = profiles.ensure(full.getId(), phone, address, localeAttribute(full),
                full.getFirstName(), full.getLastName());
        // Номер держим в Redis до подтверждённой доставки: Keycloak с User Profile
        // теряет unmanaged-атрибуты, в JWT телефона нет, и стереть ключ раньше
        // времени значит потерять номер насовсем.
        if (provisioned) {
            redis.delete(phoneKey(address));
        } else {
            log.warn("Profile provisioning failed for {}, phone kept for retry", mask(address));
        }
        log.info("Registration confirmed for {}", mask(address));
        return tokensFor(user, password);
    }

    private OtpDtos.TokenResponse tokensFor(UserRepresentation user, String password) {
        if (password == null || password.isBlank()) {
            return keycloak.issueTokensForUserId(user.getId());
        }
        return keycloak.loginWithPassword(user.getUsername(), password);
    }

    // ────────────────────────── сброс пароля ──────────────────────────

    /**
     * Всегда отвечает одинаково: по ответу нельзя понять, есть ли такой email.
     * Письмо уходит только если аккаунт действительно существует.
     */
    public int requestPasswordReset(String rawEmail, String locale) {
        String address = normalize(rawEmail);
        Optional<UserRepresentation> user = keycloak.findByEmail(address);
        if (user.isPresent() && Boolean.TRUE.equals(user.get().isEnabled())) {
            try {
                issueCode("pwd", address, locale);
            } catch (ConflictException e) {
                // Интервал и потолок продолжают действовать — письмо не уходит.
                // Но наружу отдаём тот же ответ, что и для незнакомого адреса:
                // иначе 409 на повторный запрос выдавал бы, что аккаунт существует.
                log.info("Password reset throttled for {}: {}", mask(address), e.getMessage());
            }
        } else {
            log.info("Password reset requested for unknown address {}", mask(address));
        }
        return resendIntervalSeconds();
    }

    public void confirmPasswordReset(String rawEmail, String code, String newPassword) {
        String address = normalize(rawEmail);
        if (!consumeCode("pwd", address, code)) {
            throw new FoodSaveException("CODE_INVALID", "Неверный код");
        }
        UserRepresentation user = keycloak.findByEmail(address)
                .orElseThrow(() -> new FoodSaveException("CODE_INVALID", "Неверный код"));
        keycloak.setPassword(user.getId(), newPassword);
        // Старые сессии после смены пароля недействительны.
        keycloak.logoutAllSessions(user.getId());
        log.info("Password reset completed for {}", mask(address));
    }

    // ────────────────────────── общее ──────────────────────────

    /**
     * Один код на адрес: пауза между письмами и потолок запросов за окно.
     * Пауза проверяется до генерации, чтобы повторный клик не сбрасывал живой код.
     */
    private void issueCode(String scope, String address, String locale) {
        String cooldownKey = "foodsave:%s:cooldown:%s".formatted(scope, address);
        Boolean fresh = redis.opsForValue().setIfAbsent(cooldownKey, "1", RESEND_INTERVAL);
        if (!Boolean.TRUE.equals(fresh)) {
            Long left = redis.getExpire(cooldownKey);
            throw new ConflictException("Код уже отправлен. Повторить можно через %d сек."
                    .formatted(left == null || left < 0 ? RESEND_INTERVAL.toSeconds() : left));
        }

        String attemptsKey = "foodsave:%s:attempts:%s".formatted(scope, address);
        Long attempts = redis.opsForValue().increment(attemptsKey);
        if (attempts != null && attempts == 1L) {
            redis.expire(attemptsKey, props.otp().rateLimitWindow());
        }
        if (attempts != null && attempts > props.otp().maxAttemptsPerWindow()) {
            throw new ConflictException("Слишком много запросов кода. Попробуйте через %d сек."
                    .formatted(props.otp().rateLimitWindow().toSeconds()));
        }

        // Действующий код не меняем: человек часто вводит код из первого письма,
        // уже нажав «отправить ещё раз», и новый код делал старый неверным.
        // Письмо уходит с тем же кодом, срок жизни продлевается.
        String codeKey = "foodsave:%s:code:%s".formatted(scope, address);
        String existing = redis.opsForValue().get(codeKey);
        String code = existing != null ? existing : generateCode(props.otp().length());
        redis.opsForValue().set(codeKey, code, props.otp().ttl());
        // Счётчик попыток живёт не меньше кода: продлили код — продлеваем и счётчик,
        // иначе он истекал раньше и давал новые попытки на тот же код. Новый код — с нуля.
        String failsKey = "foodsave:%s:fails:%s".formatted(scope, address);
        if (existing != null) redis.expire(failsKey, props.otp().ttl());
        else redis.delete(failsKey);
        email.sendOtp(address, code, locale);
    }

    /**
     * @throws FoodSaveException с кодом {@code CODE_EXPIRED}, если кода в хранилище
     *         уже нет, и {@code CODE_INVALID}, если он есть, но не совпал.
     *         Разница важна: в первом случае надо просить новый код, во втором —
     *         перепечатать этот. Раньше оба случая выглядели одинаково, и человек
     *         вводил протухший код по кругу.
     */
    /**
     * Приводит введённый код к виду, в котором он лежит в хранилище.
     *
     * <p>С телефона код приезжает не таким, каким его набрали: автозаполнение
     * добавляет пробел в конце, из письма копируют вместе с неразрывным
     * пробелом, поле из шести ячеек склеивают через разделитель. А если клиент
     * трактует код как число, у кода вида {@code 042808} пропадает ведущий
     * ноль. Всё это раньше не доходило даже до сравнения: строгая проверка
     * длины отбивала запрос, и человек видел «неверный код» на верном коде.</p>
     */
    private String normalizeCode(String raw) {
        if (raw == null) return "";
        String digits = raw.replaceAll("\\D", "");
        int length = props.otp().length();
        if (digits.length() < length && !digits.isEmpty()) {
            // Ведущие нули мог срезать клиент, разобравший код как число.
            digits = "0".repeat(length - digits.length()) + digits;
        }
        return digits;
    }

    private boolean consumeCode(String scope, String address, String rawCode) {
        String code = normalizeCode(rawCode);
        String key = "foodsave:%s:code:%s".formatted(scope, address);
        String failsKey = "foodsave:%s:fails:%s".formatted(scope, address);
        String stored = redis.opsForValue().get(key);
        if (stored == null) {
            throw new FoodSaveException("CODE_EXPIRED",
                    "Срок действия кода истёк. Запросите новый");
        }
        // Код живёт долго и при повторной отправке не меняется — без счётчика его
        // перебирали запросами (сброс пароля = захват аккаунта). Попытку считаем ДО
        // сравнения (атомарный INCR), чтобы параллельные запросы не обходили лимит.
        Long tries = redis.opsForValue().increment(failsKey);
        if (tries != null && tries == 1L) redis.expire(failsKey, props.otp().ttl());
        if (tries != null && tries > MAX_WRONG_CODES) {
            redis.delete(key);
            throw new FoodSaveException("CODE_EXPIRED",
                    "Слишком много неверных попыток. Запросите новый код");
        }
        if (!stored.equals(code)) {
            if (tries != null && tries == MAX_WRONG_CODES) redis.delete(key);
            return false;
        }
        redis.delete(key);
        redis.delete(failsKey);
        redis.delete("foodsave:%s:attempts:%s".formatted(scope, address));
        redis.delete("foodsave:%s:cooldown:%s".formatted(scope, address));
        return true;
    }

    /** Телефон — второй идентификатор входа, поэтому он должен быть уникален. */
    private void requirePhoneFree(String phone, String ownerEmail) {
        if (phone == null || phone.isBlank()) return;
        keycloak.findByUsername(phone).ifPresent(user -> {
            if (!ownerEmail.equalsIgnoreCase(user.getEmail())) {
                throw new ConflictException("Этот номер телефона уже привязан к другому аккаунту");
            }
        });
    }

    private static String generateCode(int length) {
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) sb.append(RNG.nextInt(10));
        return sb.toString();
    }

    private static String phoneKey(String address) {
        return "foodsave:reg:phone:" + address;
    }

    private static String phoneAttribute(UserRepresentation user) {
        return attribute(user, "phone");
    }

    private static String localeAttribute(UserRepresentation user) {
        String locale = attribute(user, "locale");
        return locale == null ? "ru" : locale;
    }

    private static String attribute(UserRepresentation user, String name) {
        if (user.getAttributes() == null) return null;
        java.util.List<String> values = user.getAttributes().get(name);
        return values == null || values.isEmpty() ? null : values.get(0);
    }

    private static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private static String mask(String email) {
        int at = email.indexOf('@');
        return at <= 1 ? "***" : email.charAt(0) + "***" + email.substring(at);
    }
}
