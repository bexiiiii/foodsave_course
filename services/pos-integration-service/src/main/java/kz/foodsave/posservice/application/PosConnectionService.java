package kz.foodsave.posservice.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import kz.foodsave.posservice.adapter.PosException;
import kz.foodsave.posservice.adapter.PosHttp;
import kz.foodsave.posservice.domain.PosCredentials;
import kz.foodsave.posservice.domain.PosCredentialsRepository;
import kz.foodsave.posservice.domain.SyncRun;
import kz.foodsave.posservice.domain.SyncRunRepository;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.InetAddress;
import java.net.URI;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Подключение кассы к заведению — общая логика для кабинета партнёра и админки.
 * Контроллеры отличаются только тем, откуда берут partnerId.
 */
@Service
public class PosConnectionService {

    /** Поля credentials, которые никогда не уходят наружу целиком. */
    private static final Pattern POSTER_ACCOUNT = Pattern.compile("[a-zA-Z0-9][a-zA-Z0-9-]{0,62}");

    static final Set<String> NON_SECRET_KEYS =
            Set.of("baseUrl", "login", "account_name", "organizationId", "stationCode", "restaurantId");

    private final PosCredentialsRepository repo;
    private final SyncRunRepository runs;
    private final PosSyncService sync;
    private final ObjectMapper mapper = new ObjectMapper();

    public PosConnectionService(PosCredentialsRepository repo, SyncRunRepository runs, PosSyncService sync) {
        this.repo = repo;
        this.runs = runs;
        this.sync = sync;
    }

    /** Действующее подключение (отключённое мягко — не в счёт). */
    public Optional<PosCredentials> find(UUID partnerId) {
        return repo.findById(partnerId).filter(c -> !c.isDeleted());
    }

    /** Вместе с отключённым — админке показать, кто и почему отключил. */
    public Optional<PosCredentials> findIncludingDeleted(UUID partnerId) {
        return repo.findById(partnerId);
    }

    public java.util.List<SyncRun> history(UUID partnerId) {
        return runs.findTop20ByPartnerIdOrderByStartedAtDesc(partnerId);
    }

    @org.springframework.beans.factory.annotation.Value("${foodsave.pos.sync.default-interval-minutes:10}")
    private int defaultIntervalMinutes = 10;

    public static final int MIN_INTERVAL_MINUTES = 5;
    public static final int MAX_INTERVAL_MINUTES = 1440;

    /** Как часто тянуть меню из кассы этого заведения, минут (5–1440). */
    @Transactional
    public PosCredentials setSyncInterval(UUID partnerId, int minutes) {
        if (minutes < MIN_INTERVAL_MINUTES || minutes > MAX_INTERVAL_MINUTES) {
            throw new FoodSaveException("BAD_SYNC_INTERVAL", "Интервал — от 5 минут до суток");
        }
        PosCredentials c = find(partnerId)
                .orElseThrow(() -> new NotFoundException("PosCredentials", partnerId.toString()));
        c.setSyncIntervalMinutes(minutes);
        return repo.save(c);
    }

    public Optional<SyncRun> lastSync(UUID partnerId) {
        return runs.findFirstByPartnerIdOrderByStartedAtDesc(partnerId);
    }

    @Transactional
    public PosCredentials upsert(UUID partnerId, String adapterName, String credentialsJson) {
        requireKnownAdapter(adapterName);
        validateDestination(adapterName, credentialsJson);
        Optional<PosCredentials> before = repo.findById(partnerId);
        String event = before.isEmpty() || before.get().isDeleted() ? "CONNECTED"
                : before.get().getAdapterName().equalsIgnoreCase(adapterName) ? "UPDATED" : "CONNECTED";
        PosCredentials credentials = before
                .orElseGet(() -> {
                    PosCredentials fresh = new PosCredentials(partnerId, adapterName, credentialsJson);
                    fresh.setSyncIntervalMinutes(Math.max(MIN_INTERVAL_MINUTES,
                            Math.min(MAX_INTERVAL_MINUTES, defaultIntervalMinutes)));
                    return fresh;
                });
        credentials.update(adapterName, credentialsJson);
        PosCredentials saved = repo.save(credentials);
        recordEvent(partnerId, adapterName, event, null);
        return saved;
    }

    /** Подключение, правка и отключение — в историю (переживает повторное подключение). */
    public void recordEvent(UUID partnerId, String adapterName, String status, String note) {
        String trigger = kz.foodsave.shared.security.SecurityUtils.hasRole("ADMIN")
                || kz.foodsave.shared.security.SecurityUtils.hasRole("SUPER_ADMIN") ? "ADMIN" : "PARTNER";
        runs.save(SyncRun.event(partnerId, adapterName, status, trigger, actorName(), note));
    }

    private static String actorName() {
        var jwt = kz.foodsave.shared.security.SecurityUtils.currentJwt();
        return jwt.map(j -> j.getClaimAsString("email"))
                .or(() -> jwt.map(j -> j.getClaimAsString("preferred_username"))).orElse(null);
    }

    private static UUID actorId() {
        return kz.foodsave.shared.security.SecurityUtils.currentKeycloakId().map(UUID::fromString).orElse(null);
    }

    /**
     * Админ не видит сохранённые секреты, поэтому при правке той же кассы пустое секретное
     * поле означает «оставить как было». Служебные поля (адрес, аккаунт, логин...) берутся
     * ровно из запроса. Если хоть одно из них изменилось — сохранённые секреты к новому
     * адресу не подставляем: их нужно ввести заново, иначе редактор мог бы увести ключ
     * заведения на свой сервер. Для другой кассы берём ровно то, что прислали.
     */
    public String mergeWithStored(UUID partnerId, String adapterName, String credentialsJson) {
        ObjectNode incoming = parseObject(credentialsJson);
        Optional<PosCredentials> stored = repo.findById(partnerId)
                .filter(c -> !c.isDeleted())
                .filter(c -> c.getAdapterName().equalsIgnoreCase(adapterName));
        if (stored.isEmpty()) return withoutBlanks(incoming).toString();
        ObjectNode old = parseObject(stored.get().getCredentials());

        boolean routingChanged = false;
        for (String key : NON_SECRET_KEYS) {
            if (!text(incoming, key).equals(text(old, key))) {
                routingChanged = true;
                break;
            }
        }

        ObjectNode merged = withoutBlanks(incoming);
        for (Map.Entry<String, JsonNode> e : old.properties()) {
            String key = e.getKey();
            if (NON_SECRET_KEYS.contains(key) || merged.has(key)) continue;
            if (routingChanged) {
                throw new FoodSaveException("POS_SECRETS_REQUIRED", "При смене адреса введите ключи заново");
            }
            merged.set(key, e.getValue());
        }
        return merged.toString();
    }

    /**
     * Куда сервис пойдёт с ключами заведения. Только https, только публичные адреса —
     * иначе через «адрес кассы» можно дотянуться до внутренней сети или метаданных облака.
     */
    public void validateDestination(String adapterName, String credentialsJson) {
        ObjectNode node = parseObject(credentialsJson);
        String account = text(node, "account_name");
        if (!account.isEmpty() && !POSTER_ACCOUNT.matcher(account).matches()) {
            throw new FoodSaveException("INVALID_POS_DESTINATION",
                    "Аккаунт Poster: только латиница, цифры и дефис");
        }
        String baseUrl = text(node, "baseUrl");
        if (!baseUrl.isEmpty()) requirePublicHttps(baseUrl);
    }

    static void requirePublicHttps(String url) {
        URI uri;
        try {
            uri = new URI(url.trim());
        } catch (Exception e) {
            throw invalidDestination("Адрес сервера кассы указан неверно");
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getHost().isBlank()
                || uri.getRawUserInfo() != null) {
            throw invalidDestination("Адрес сервера кассы должен начинаться с https://");
        }
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(uri.getHost());
        } catch (Exception e) {
            throw invalidDestination("Адрес сервера кассы не найден");
        }
        for (InetAddress a : addresses) {
            if (!isPublic(a)) throw invalidDestination("Адрес сервера кассы должен быть публичным");
        }
    }

    static boolean isPublic(InetAddress a) {
        return PosHttp.isPublic(a);
    }

    private static FoodSaveException invalidDestination(String message) {
        return new FoodSaveException("INVALID_POS_DESTINATION", message);
    }

    private static String text(ObjectNode node, String key) {
        JsonNode v = node.get(key);
        return v == null || v.isNull() ? "" : v.asText("").trim();
    }

    private static ObjectNode withoutBlanks(ObjectNode in) {
        ObjectNode out = in.objectNode();
        for (Map.Entry<String, JsonNode> e : in.properties()) {
            JsonNode v = e.getValue();
            if (v.isNull() || (v.isTextual() && v.asText().isBlank())) continue;
            out.set(e.getKey(), v);
        }
        return out;
    }

    /**
     * «Проверить связь»: реально авторизуется в кассе. Успех — true; иначе
     * {@link FoodSaveException} с причиной, которую видит заведение
     * («Неверный логин или пароль», «Неверный API-логин», «Сервер кассы не отвечает»).
     */
    public boolean testConnection(String adapterName, String credentialsJson) {
        requireKnownAdapter(adapterName);
        validateDestination(adapterName, credentialsJson);
        return verify(adapterName, credentialsJson);
    }

    public boolean testStored(UUID partnerId) {
        PosCredentials c = find(partnerId)
                .orElseThrow(() -> new NotFoundException("PosCredentials", partnerId.toString()));
        validateDestination(c.getAdapterName(), c.getCredentials());
        return verify(c.getAdapterName(), c.getCredentials());
    }

    private boolean verify(String adapterName, String credentialsJson) {
        try {
            sync.verifyConnection(adapterName, credentialsJson);
            return true;
        } catch (PosException e) {
            String code = switch (e.kind()) {
                case AUTH -> "POS_AUTH_FAILED";
                case UNREACHABLE -> "POS_UNREACHABLE";
                case BLOCKED -> "INVALID_POS_DESTINATION";
                case GENERIC -> "POS_CONNECTION_FAILED";
            };
            String message = e.getMessage() == null || e.getMessage().isBlank()
                    ? "Касса не ответила, проверьте данные" : e.getMessage();
            throw new FoodSaveException(code, message);
        }
    }

    /**
     * Отключить кассу — мягко: строка остаётся с отметкой кто, когда и почему,
     * ключи стираются, синхронизация останавливается. Повторное подключение её оживит.
     */
    @Transactional
    public boolean disconnect(UUID partnerId) {
        return disconnect(partnerId, null);
    }

    @Transactional
    public boolean disconnect(UUID partnerId, String reason) {
        Optional<PosCredentials> found = find(partnerId);
        if (found.isEmpty()) return false;
        PosCredentials c = found.get();
        String why = reason == null || reason.isBlank() ? null : reason.trim();
        c.softDelete(actorId(), actorName(), why);
        repo.save(c);
        recordEvent(partnerId, c.getAdapterName(), "DISCONNECTED", why);
        return true;
    }

    public void requireKnownAdapter(String name) {
        boolean known = name != null && sync.adapterNames().stream().anyMatch(a -> a.equalsIgnoreCase(name));
        if (!known) {
            throw new FoodSaveException("UNKNOWN_POS_ADAPTER",
                    "Адаптер '" + name + "' не поддерживается. Доступны: " + sync.adapterNames());
        }
    }

    /** Credentials без секретов: служебные поля как есть, ключи и пароли — «****1234». */
    public Map<String, String> maskedFields(PosCredentials c) {
        Map<String, String> out = new LinkedHashMap<>();
        ObjectNode node;
        try {
            node = parseObject(c.getCredentials());
        } catch (FoodSaveException e) {
            return out;
        }
        for (Map.Entry<String, JsonNode> e : node.properties()) {
            String value = e.getValue().isValueNode() ? e.getValue().asText() : "";
            out.put(e.getKey(), NON_SECRET_KEYS.contains(e.getKey()) ? value : mask(value));
        }
        return out;
    }

    static String mask(String value) {
        if (value == null || value.isEmpty()) return "";
        if (value.length() <= 8) return "****";
        return "****" + value.substring(value.length() - 4);
    }

    private ObjectNode parseObject(String json) {
        try {
            JsonNode node = mapper.readTree(json == null || json.isBlank() ? "{}" : json);
            if (node instanceof ObjectNode o) return o;
        } catch (Exception ignored) {
            // ниже — единая ошибка
        }
        throw new FoodSaveException("INVALID_POS_CREDENTIALS", "Данные кассы должны быть JSON-объектом");
    }

    public record LastSync(String status, Instant startedAt, Instant finishedAt,
                           int itemsSynced, int itemsFailed, String errorMessage,
                           String trigger, int categoriesSynced, int itemsUnchanged, int itemsRemoved,
                           String adapterName, String actorName, String note) {
        public static LastSync from(SyncRun r) {
            return new LastSync(r.getStatus(), r.getStartedAt(), r.getFinishedAt(),
                    r.getItemsSynced(), r.getItemsFailed(), r.getErrorMessage(),
                    r.getTrigger(), r.getCategoriesSynced(), r.getItemsUnchanged(), r.getItemsRemoved(),
                    r.getAdapterName(), r.getActorName(), r.getNote());
        }
    }
}
