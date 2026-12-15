package kz.foodsave.posservice.adapter;

import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.SystemDefaultDnsResolver;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.util.Timeout;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Единственный способ ходить из сервиса к кассам. Адрес кассы задаёт заведение, поэтому
 * проверка «адрес публичный» делается не один раз при сохранении, а на каждом соединении:
 * <ul>
 *   <li>DNS резолвим сами и соединяемся ровно с проверенным IP — DNS-rebinding не проходит;</li>
 *   <li>IP-литерал в URL проверяется до запроса;</li>
 *   <li>редиректы не выполняются (3xx — ошибка), прокси из системных свойств не используется;</li>
 *   <li>короткие таймауты и ограничение размера ответа.</li>
 * </ul>
 */
public final class PosHttp {

    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    static final Duration READ_TIMEOUT = Duration.ofSeconds(30);
    static final long MAX_RESPONSE_BYTES = 20L * 1024 * 1024;

    public static final String UNREACHABLE = "Сервер кассы не отвечает";
    public static final String BLOCKED = "Адрес сервера кассы должен быть публичным";

    private static final RestClient SHARED = build(PosHttp::isPublic, true, CONNECT_TIMEOUT, READ_TIMEOUT,
            MAX_RESPONSE_BYTES);

    private PosHttp() {}

    /** Клиент для всех вызовов касс: только https, только публичные адреса. */
    public static RestClient client() {
        return SHARED;
    }

    /** Для тестов: своя политика адресов и схемы. */
    static RestClient build(Predicate<InetAddress> allowed, boolean httpsOnly,
                            Duration connectTimeout, Duration readTimeout, long maxBytes) {
        DnsResolver resolver = new FilteringDnsResolver(allowed);
        var connections = PoolingHttpClientConnectionManagerBuilder.create()
                .setDnsResolver(resolver)
                .setDefaultConnectionConfig(ConnectionConfig.custom()
                        .setConnectTimeout(Timeout.of(connectTimeout))
                        .setSocketTimeout(Timeout.of(readTimeout))
                        .build())
                .setMaxConnTotal(50)
                .setMaxConnPerRoute(10)
                .build();
        CloseableHttpClient httpClient = HttpClients.custom()
                .setConnectionManager(connections)
                .setDefaultRequestConfig(RequestConfig.custom()
                        .setConnectionRequestTimeout(Timeout.of(connectTimeout))
                        .setResponseTimeout(Timeout.of(readTimeout))
                        .setRedirectsEnabled(false)
                        .build())
                .disableRedirectHandling()
                .disableCookieManagement()
                .disableAuthCaching()
                .build();
        return RestClient.builder()
                .requestFactory(new HttpComponentsClientHttpRequestFactory(httpClient))
                .requestInterceptor(guard(allowed, httpsOnly, maxBytes))
                .build();
    }

    private static ClientHttpRequestInterceptor guard(Predicate<InetAddress> allowed, boolean httpsOnly,
                                                      long maxBytes) {
        return (request, body, execution) -> {
            URI uri = request.getURI();
            if (httpsOnly && !"https".equalsIgnoreCase(uri.getScheme())) {
                throw new PosException(PosException.Kind.BLOCKED, "Адрес сервера кассы должен начинаться с https://");
            }
            if (uri.getHost() == null || uri.getRawUserInfo() != null) {
                throw new PosException(PosException.Kind.BLOCKED, "Адрес сервера кассы указан неверно");
            }
            String host = uri.getHost();
            if (isIpLiteral(host)) {
                InetAddress literal = InetAddress.getByName(host.replace("[", "").replace("]", ""));
                if (!allowed.test(literal)) throw new PosException(PosException.Kind.BLOCKED, BLOCKED);
            }
            ClientHttpResponse response = execution.execute(request, body);
            HttpStatusCode status = response.getStatusCode();
            if (status.is3xxRedirection()) {
                response.close();
                throw new PosException(PosException.Kind.BLOCKED,
                        "Сервер кассы перенаправляет запрос — укажите точный адрес сервера");
            }
            return new LimitedResponse(response, maxBytes);
        };
    }

    private static boolean isIpLiteral(String host) {
        return host.startsWith("[") || host.indexOf(':') >= 0 || host.matches("[0-9.]+");
    }

    // ────────────────────────── адреса ──────────────────────────

    /** Публичный unicast-адрес: не loopback/частный/link-local/CGNAT/служебный, в т.ч. внутри IPv6. */
    public static boolean isPublic(InetAddress a) {
        if (a == null) return false;
        if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress()
                || a.isSiteLocalAddress() || a.isMulticastAddress()) return false;
        byte[] b = a.getAddress();
        if (b.length == 16) return isPublicV6(b);
        int o0 = b[0] & 0xFF, o1 = b[1] & 0xFF, o2 = b[2] & 0xFF;
        if (o0 == 0 || o0 == 10 || o0 == 127) return false;
        if (o0 == 100 && o1 >= 64 && o1 <= 127) return false;    // 100.64/10 CGNAT
        if (o0 == 169 && o1 == 254) return false;                // link-local, метаданные облака
        if (o0 == 172 && o1 >= 16 && o1 <= 31) return false;
        if (o0 == 192 && o1 == 168) return false;
        if (o0 == 192 && o1 == 0 && (o2 == 0 || o2 == 2)) return false;
        if (o0 == 192 && o1 == 88 && o2 == 99) return false;     // 6to4 relay anycast
        if (o0 == 198 && (o1 == 18 || o1 == 19)) return false;   // бенчмарк-сети
        if (o0 == 198 && o1 == 51 && o2 == 100) return false;
        if (o0 == 203 && o1 == 0 && o2 == 113) return false;
        return o0 < 224;                                         // multicast/reserved/broadcast
    }

    private static boolean isPublicV6(byte[] b) {
        if ((b[0] & 0xFE) == 0xFC) return false;                              // fc00::/7 unique local
        if ((b[0] & 0xFF) == 0xFE && (b[1] & 0xC0) == 0xC0) return false;      // fec0::/10 site-local
        if ((b[0] & 0xFF) == 0xFF) return false;                              // multicast
        if (b[0] == 0x20 && b[1] == 0x01 && b[2] == 0x0D && (b[3] & 0xFF) == 0xB8) return false; // 2001:db8::/32
        if (b[0] == 0x20 && b[1] == 0x01 && b[2] == 0 && b[3] == 0) return false; // Teredo 2001::/32
        if (b[0] == 0x20 && b[1] == 0x02) {                                   // 6to4: 2002:a.b.c.d::/48
            return isPublicV4(b[2], b[3], b[4], b[5]);
        }
        if (b[0] == 0 && b[1] == 0x64 && (b[2] & 0xFF) == 0xFF && (b[3] & 0xFF) == 0x9B) { // NAT64 64:ff9b::/96 и /48
            return isPublicV4(b[12], b[13], b[14], b[15]);
        }
        boolean zeroPrefix = true;
        for (int i = 0; i < 10; i++) if (b[i] != 0) { zeroPrefix = false; break; }
        if (zeroPrefix) {
            // ::ffff:a.b.c.d (mapped), ::a.b.c.d (compatible), ::ffff:0:a.b.c.d — проверяем вложенный IPv4
            boolean mapped = (b[10] == (byte) 0xFF && b[11] == (byte) 0xFF) || (b[10] == 0 && b[11] == 0);
            if (mapped) return isPublicV4(b[12], b[13], b[14], b[15]);
        }
        return true;
    }

    private static boolean isPublicV4(byte b0, byte b1, byte b2, byte b3) {
        try {
            return isPublic(InetAddress.getByAddress(new byte[]{b0, b1, b2, b3}));
        } catch (UnknownHostException e) {
            return false;
        }
    }

    /** Резолвим сами и отдаём соединению только разрешённые адреса; хоть один запретный — отказ целиком. */
    static final class FilteringDnsResolver implements DnsResolver {
        private final Predicate<InetAddress> allowed;

        FilteringDnsResolver(Predicate<InetAddress> allowed) {
            this.allowed = allowed;
        }

        @Override
        public InetAddress[] resolve(String host) throws UnknownHostException {
            InetAddress[] all = SystemDefaultDnsResolver.INSTANCE.resolve(host);
            if (all == null || all.length == 0) throw new UnknownHostException(host);
            for (InetAddress a : all) {
                if (!allowed.test(a)) throw new BlockedAddressException(host);
            }
            return all;
        }

        @Override
        public List<InetSocketAddress> resolve(String host, int port) throws UnknownHostException {
            List<InetSocketAddress> out = new ArrayList<>();
            for (InetAddress a : resolve(host)) out.add(new InetSocketAddress(a, port));
            return out;
        }

        @Override
        public String resolveCanonicalHostname(String host) throws UnknownHostException {
            return SystemDefaultDnsResolver.INSTANCE.resolveCanonicalHostname(host);
        }
    }

    static final class BlockedAddressException extends UnknownHostException {
        BlockedAddressException(String host) {
            super("POS host resolves to a non-public address: " + host);
        }
    }

    static final class ResponseTooLargeException extends IOException {
        ResponseTooLargeException() {
            super("POS response exceeds " + MAX_RESPONSE_BYTES + " bytes");
        }
    }

    // ────────────────────────── ошибки ──────────────────────────

    /**
     * Переводит исключение HTTP-слоя в {@link PosException} с понятным заведению текстом.
     *
     * @param authMessage что сказать при 401/403 («Неверный логин или пароль», «Неверный API-логин»...)
     */
    public static PosException translate(Exception e, String authMessage) {
        if (e instanceof PosException p) return p;
        if (e instanceof HttpClientErrorException h) {
            int code = h.getStatusCode().value();
            if (code == 401 || code == 403) return new PosException(PosException.Kind.AUTH, authMessage, e);
            if (code == 429) return new PosException(PosException.Kind.UNREACHABLE,
                    "Касса ограничила частоту запросов, попробуйте позже", e);
            return new PosException("Касса отклонила запрос (HTTP " + code + ")", e);
        }
        if (e instanceof HttpServerErrorException h) {
            return new PosException(PosException.Kind.UNREACHABLE,
                    "Сервер кассы вернул ошибку (HTTP " + h.getStatusCode().value() + "), попробуйте позже", e);
        }
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof PosException p) return p;
            if (t instanceof BlockedAddressException) return new PosException(PosException.Kind.BLOCKED, BLOCKED, e);
            if (t instanceof ResponseTooLargeException) {
                return new PosException("Касса вернула слишком большой ответ", e);
            }
        }
        if (e instanceof IllegalArgumentException) {   // URL не разобрался — запрос не уходил
            return new PosException(PosException.Kind.BLOCKED, "Адрес сервера кассы указан неверно", e);
        }
        if (e instanceof RestClientException) {
            return new PosException(PosException.Kind.UNREACHABLE, UNREACHABLE, e);
        }
        return new PosException("Ошибка обмена с кассой: " + e.getClass().getSimpleName(), e);
    }

    // ────────────────────────── ограничение ответа ──────────────────────────

    private static final class LimitedResponse implements ClientHttpResponse {
        private final ClientHttpResponse delegate;
        private final long maxBytes;
        private InputStream body;

        LimitedResponse(ClientHttpResponse delegate, long maxBytes) {
            this.delegate = delegate;
            this.maxBytes = maxBytes;
        }

        @Override public HttpStatusCode getStatusCode() throws IOException { return delegate.getStatusCode(); }
        @Override public String getStatusText() throws IOException { return delegate.getStatusText(); }
        @Override public HttpHeaders getHeaders() { return delegate.getHeaders(); }
        @Override public void close() { delegate.close(); }

        @Override
        public InputStream getBody() throws IOException {
            if (body == null) {
                long declared = delegate.getHeaders().getContentLength();
                if (declared > maxBytes) throw new ResponseTooLargeException();
                body = new LimitedInputStream(delegate.getBody(), maxBytes);
            }
            return body;
        }
    }

    static final class LimitedInputStream extends FilterInputStream {
        private final long max;
        private long read;

        LimitedInputStream(InputStream in, long max) {
            super(in);
            this.max = max;
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b >= 0) count(1);
            return b;
        }

        @Override
        public int read(byte[] buf, int off, int len) throws IOException {
            int n = super.read(buf, off, len);
            if (n > 0) count(n);
            return n;
        }

        private void count(long n) throws IOException {
            read += n;
            if (read > max) throw new ResponseTooLargeException();
        }
    }
}
