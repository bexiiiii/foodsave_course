package kz.foodsave.posservice.adapter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * r_keeper 7 adapter — XML-интерфейс RK7.
 *
 * <p>Документация: <a href="https://docs.rkeeper.ru/rk7/latest/ru/xml-interfejs-r_keeper-7-19605640.html">
 * XML-интерфейс r_keeper 7</a>.</p>
 *
 * <p><b>Только чтение меню</b>: номенклатура + цены + остатки. Заказы FoodSave в RK7 не пишем.</p>
 *
 * <p><b>Транспорт:</b> {@code POST http(s)://<host>:<HTTPDataPort>/rk7api/v0/xmlinterface.xml},
 * тело — {@code <RK7Query><RK7CMD .../></RK7Query>} в UTF-8, авторизация — HTTP Basic
 * (имя и пароль работника с правом HTTP_Access).</p>
 *
 * <p><b>Credentials JSON:</b>
 * {@code { "baseUrl": "https://10.0.0.5:9000", "login": "...", "password": "...", "stationCode": "1" }}.
 * {@code stationCode} — код станции для {@code GetOrderMenu} (цены и остатки), по умолчанию 1.</p>
 *
 * <p><b>Единицы:</b> RK7 отдаёт цену в копейках/тиынах (делим на 100), остаток — в тысячных
 * долях порции (делим на 1000). Позиции без данных о цене получают 0, без остатка —
 * {@link #DEFAULT_STOCK}.</p>
 */
@Component
public class RKeeperAdapter implements IPosAdapter {

    private static final Logger log = LoggerFactory.getLogger(RKeeperAdapter.class);
    private static final int DEFAULT_STOCK = 999;
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final String API_PATH = "/rk7api/v0/xmlinterface.xml";

    private static final String MENU_QUERY =
            "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
            + "<RK7Query><RK7CMD CMD=\"GetRefData\" RefName=\"MENUITEMS\" onlyActive=\"1\"/></RK7Query>";
    private static final String CATEGORIES_QUERY =
            "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
            + "<RK7Query><RK7CMD CMD=\"GetRefData\" RefName=\"%s\" onlyActive=\"1\"/></RK7Query>";
    /** Лёгкий запрос для «Проверить связь»: требует ту же авторизацию, но не тянет справочник. */
    private static final String SYSTEM_INFO_QUERY =
            "<?xml version=\"1.0\" encoding=\"utf-8\"?><RK7Query><RK7CMD CMD=\"GetSystemInfo\"/></RK7Query>";
    private static final String BAD_LOGIN = "Неверный логин или пароль";
    private static final String ORDER_MENU_QUERY =
            "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
            + "<RK7Query><RK7CMD CMD=\"GetOrderMenu\"><Station code=\"%s\"/></RK7CMD></RK7Query>";

    private final ObjectMapper mapper = new ObjectMapper();
    private final RestClient http = PosHttp.client();
    private final String categoriesRefName;

    public RKeeperAdapter(
            @Value("${foodsave.pos.rkeeper.categories-ref:MenuItemsGroups}") String categoriesRefName) {
        this.categoriesRefName = categoriesRefName;
    }

    @Override
    public String getName() { return "rkeeper"; }

    @Override
    public void verifyConnection(String credentialsJson) throws PosException {
        query(parseCreds(credentialsJson), SYSTEM_INFO_QUERY);
    }

    @Override
    public List<PosCategory> fetchCategories(String credentialsJson) throws PosException {
        Creds c = parseCreds(credentialsJson);
        List<PosCategory> out = new ArrayList<>();
        Document doc;
        try {
            doc = query(c, String.format(CATEGORIES_QUERY, categoriesRefName));
        } catch (PosException e) {
            // Набор справочников отличается между сборками RK7 — дерево категорий необязательно.
            log.debug("r_keeper categories ref '{}' unavailable: {}", categoriesRefName, e.getMessage());
            return List.of();
        }
        for (Element item : items(doc)) {
            String ident = attr(item, "Ident");
            if (ident == null || ident.isBlank()) continue;
            out.add(new PosCategory(
                    ident,
                    blankToNull(attr(item, "MainParentIdent")),
                    firstNonBlank(attr(item, "Name"), attr(item, "AltName"), ""),
                    parseInt(attr(item, "Code"), 0),
                    !isActive(item)));
        }
        return out;
    }

    @Override
    public List<PosMenuItem> fetchMenu(String credentialsJson) throws PosException {
        Creds c = parseCreds(credentialsJson);
        Map<String, Dish> sellable = fetchOrderMenu(c);

        List<PosMenuItem> out = new ArrayList<>();
        for (Element item : items(query(c, MENU_QUERY))) {
            String ident = attr(item, "Ident");
            if (ident == null || ident.isBlank()) continue;

            Dish dish = sellable.get(ident);
            boolean hidden = !isActive(item) || (dish == null);   // нет в меню станции → не продаётся

            out.add(new PosMenuItem(
                    ident,
                    blankToNull(attr(item, "MainParentIdent")),
                    firstNonBlank(attr(item, "Name"), attr(item, "AltName"), ""),
                    blankToNull(firstNonBlank(attr(item, "Description"), attr(item, "Comment"), null)),
                    dish == null ? BigDecimal.ZERO : dish.price(),
                    dish == null ? 0 : dish.quantity(),
                    null,
                    weightGrams(item),
                    parseInt(attr(item, "Calories"), 0),
                    hidden,
                    List.of()));
        }
        return out;
    }

    // ────────────────────────── GetOrderMenu ──────────────────────────

    /** Цены и остатки по станции: {@code Ident → (price, quantity)}. */
    private Map<String, Dish> fetchOrderMenu(Creds c) throws PosException {
        Map<String, Dish> out = new HashMap<>();
        Document doc;
        try {
            doc = query(c, String.format(ORDER_MENU_QUERY, c.stationCode()));
        } catch (PosException e) {
            log.warn("r_keeper GetOrderMenu failed ({}), menu will have no prices", e.getMessage());
            return out;
        }
        for (Element dish : elementsByTag(doc, "Dish")) {
            String ident = firstNonBlank(attr(dish, "Ident"), attr(dish, "ID"), null);
            if (ident == null || ident.isBlank()) continue;
            BigDecimal price = new BigDecimal(parseLong(attr(dish, "Price"), 0L))
                    .divide(HUNDRED, 2, RoundingMode.HALF_UP);
            String rawQty = firstNonBlank(attr(dish, "Quantity"), attr(dish, "quantity"), null);
            int qty = rawQty == null ? DEFAULT_STOCK : (int) (parseLong(rawQty, 0L) / 1000L);
            out.put(ident, new Dish(price, qty));
        }
        return out;
    }

    // ────────────────────────── transport ──────────────────────────

    private Document query(Creds c, String xmlBody) throws PosException {
        String url = c.baseUrl() + API_PATH;
        String responseXml;
        try {
            responseXml = http.post()
                    .uri(url)
                    .header("Authorization", basicAuth(c.login(), c.password()))
                    .contentType(MediaType.APPLICATION_XML)
                    .body(xmlBody)
                    .retrieve()
                    .body(String.class);
        } catch (Exception e) {
            throw PosHttp.translate(e, BAD_LOGIN);
        }
        if (responseXml == null || responseXml.isBlank()) {
            throw new PosException("Сервер r_keeper вернул пустой ответ");
        }
        Document doc = parseXml(responseXml);
        Element root = doc.getDocumentElement();
        String status = attr(root, "Status");
        if (status != null && !status.isBlank() && !"Ok".equalsIgnoreCase(status)) {
            String error = firstNonBlank(attr(root, "ErrorText"), attr(root, "ErrorMessage"), status);
            String lower = error == null ? "" : error.toLowerCase();
            if (lower.contains("password") || lower.contains("парол") || lower.contains("access")
                    || lower.contains("доступ") || lower.contains("auth")) {
                throw PosException.auth(BAD_LOGIN);
            }
            throw new PosException("r_keeper: " + error);
        }
        return doc;
    }

    private static Document parseXml(String xml) throws PosException {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setExpandEntityReferences(false);
            return factory.newDocumentBuilder()
                    .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new PosException("r_keeper XML parse failed: " + e.getMessage(), e);
        }
    }

    private static String basicAuth(String login, String password) {
        String creds = login + ":" + password;
        return "Basic " + Base64.getEncoder().encodeToString(creds.getBytes(StandardCharsets.UTF_8));
    }

    // ────────────────────────── XML helpers ──────────────────────────

    /** Объекты справочника: {@code <Item .../>} внутри {@code <Items>}. */
    private static List<Element> items(Document doc) {
        return elementsByTag(doc, "Item");
    }

    private static List<Element> elementsByTag(Document doc, String tag) {
        List<Element> out = new ArrayList<>();
        NodeList nodes = doc.getElementsByTagName(tag);
        for (int i = 0; i < nodes.getLength(); i++) {
            Node n = nodes.item(i);
            if (n.getNodeType() == Node.ELEMENT_NODE) out.add((Element) n);
        }
        return out;
    }

    /** Регистр имён атрибутов различается между сборками RK7 — ищем без учёта регистра. */
    private static String attr(Element el, String name) {
        String direct = el.getAttribute(name);
        if (direct != null && !direct.isEmpty()) return direct;
        NamedNodeMap attrs = el.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node a = attrs.item(i);
            if (a.getNodeName().equalsIgnoreCase(name)) return a.getNodeValue();
        }
        return null;
    }

    /** Активность объекта: {@code Status="rsActive"} / {@code Active="1"} / {@code Deleted="0"}. */
    private static boolean isActive(Element el) {
        String deleted = attr(el, "Deleted");
        if (deleted != null && ("1".equals(deleted) || "true".equalsIgnoreCase(deleted))) return false;
        String status = attr(el, "Status");
        if (status != null && !status.isBlank()) {
            return status.toLowerCase().contains("active") && !status.toLowerCase().contains("inactive");
        }
        String active = attr(el, "Active");
        return active == null || "1".equals(active) || "true".equalsIgnoreCase(active);
    }

    private static int weightGrams(Element el) {
        // RK7 хранит вес порции в килограммах (дробное) либо в граммах — берём что есть.
        String kg = attr(el, "PortionWeight");
        if (kg != null && !kg.isBlank()) {
            try {
                return new BigDecimal(kg).multiply(new BigDecimal("1000")).intValue();
            } catch (NumberFormatException ignored) {
                // формат отличается — падаем в ветку с граммами ниже
            }
        }
        return parseInt(attr(el, "Weight"), 0);
    }

    private static int parseInt(String s, int fallback) {
        try {
            return s == null || s.isBlank() ? fallback : Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static long parseLong(String s, long fallback) {
        try {
            return s == null || s.isBlank() ? fallback : Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) return v;
        }
        return null;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    // ────────────────────────── credentials ──────────────────────────

    /**
     * Адрес RK7 задаёт партнёр. Только https; публичность адреса (без loopback, частных сетей,
     * метаданных облака) проверяет {@link PosHttp} на каждом соединении — не здесь один раз.
     */
    private static void requireHttps(String baseUrl) {
        java.net.URI uri;
        try {
            uri = java.net.URI.create(baseUrl);
        } catch (IllegalArgumentException e) {
            throw new PosException("Адрес сервера r_keeper указан неверно");
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getHost().isBlank()) {
            throw new PosException(PosException.Kind.BLOCKED, "Адрес сервера r_keeper должен начинаться с https://");
        }
    }

    private Creds parseCreds(String json) throws PosException {
        try {
            JsonNode n = mapper.readTree(json);
            String baseUrl = n.path("baseUrl").asText("");
            if (baseUrl.isBlank()) throw new PosException("Укажите адрес сервера r_keeper");
            if (baseUrl.endsWith("/")) baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
            requireHttps(baseUrl);
            String login = n.path("login").asText("");
            String password = n.path("password").asText("");
            if (login.isBlank()) throw new PosException("Укажите логин r_keeper");
            String station = n.path("stationCode").asText("1");
            return new Creds(baseUrl, login, password, station.isBlank() ? "1" : station);
        } catch (PosException e) {
            throw e;
        } catch (Exception e) {
            throw new PosException("Данные r_keeper указаны неверно", e);
        }
    }

    private record Creds(String baseUrl, String login, String password, String stationCode) {}

    private record Dish(BigDecimal price, int quantity) {}
}
