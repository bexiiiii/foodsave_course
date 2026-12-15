package kz.foodsave.posservice.adapter;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PosHttpTest {

    private HttpServer server;
    private final AtomicBoolean secretHit = new AtomicBoolean();

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/redirect", ex -> {
            ex.getResponseHeaders().add("Location", "/secret");
            ex.sendResponseHeaders(302, -1);
            ex.close();
        });
        server.createContext("/secret", ex -> {
            secretHit.set(true);
            byte[] body = "secret".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.createContext("/big", ex -> {
            byte[] body = new byte[4096];
            ex.sendResponseHeaders(200, 0);   // chunked: длина заранее не известна
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.createContext("/ok", ex -> {
            byte[] body = "ok".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private String local(String path) {
        return "http://localhost:" + server.getAddress().getPort() + path;
    }

    /** Клиент, которому loopback разрешён — чтобы проверить редиректы и лимиты на локальном сервере. */
    private RestClient permissive(long maxBytes) {
        return PosHttp.build(a -> true, false, Duration.ofSeconds(2), Duration.ofSeconds(2), maxBytes);
    }

    private static PosException call(RestClient client, String url) {
        try {
            client.get().uri(url).retrieve().body(String.class);
        } catch (Exception e) {
            return PosHttp.translate(e, "auth");
        }
        throw new AssertionError("request to " + url + " should have failed");
    }

    @Test
    void rejectsNonPublicAddresses() throws Exception {
        for (String ip : new String[]{
                "127.0.0.1", "10.1.2.3", "172.16.0.1", "172.31.255.255", "192.168.1.1", "169.254.169.254",
                "100.64.0.1", "0.0.0.0", "224.0.0.1", "255.255.255.255", "192.0.0.1", "198.18.0.1",
                "::1", "::", "fe80::1", "fd00::1", "fc00::1", "fec0::1", "ff02::1",
                "::ffff:127.0.0.1", "::ffff:169.254.169.254", "::ffff:10.0.0.1", "::127.0.0.1",
                "64:ff9b::a9fe:a9fe", "64:ff9b::7f00:1", "2002:7f00:1::1", "2002:a9fe:a9fe::1",
                "2001:db8::1", "2001::1"}) {
            assertThat(PosHttp.isPublic(InetAddress.getByName(ip))).as(ip).isFalse();
        }
        for (String ip : new String[]{"8.8.8.8", "185.22.1.1", "2a00:1450:4001:80b::200e",
                "64:ff9b::808:808", "2002:808:808::1", "::ffff:8.8.8.8"}) {
            assertThat(PosHttp.isPublic(InetAddress.getByName(ip))).as(ip).isTrue();
        }
    }

    @Test
    void resolverRejectsHostnamesPointingInside() {
        var resolver = new PosHttp.FilteringDnsResolver(PosHttp::isPublic);
        assertThatThrownBy(() -> resolver.resolve("localhost"))
                .isInstanceOf(PosHttp.BlockedAddressException.class);
        assertThatThrownBy(() -> resolver.resolve("169.254.169.254", 443))
                .isInstanceOf(PosHttp.BlockedAddressException.class);
    }

    @Test
    void productionClientBlocksLiteralsSchemesAndRebindableNames() {
        RestClient client = PosHttp.client();
        for (String url : new String[]{"https://127.0.0.1/x", "https://169.254.169.254/latest/meta-data",
                "https://[::1]/", "https://[::ffff:127.0.0.1]/", "https://[fd00::1]/", "https://10.0.0.5:8443/",
                "https://2130706433/"}) {
            PosException e = call(client, url);
            assertThat(e.kind()).as(url + " -> " + e.getMessage() + " / " + e.getCause()).isEqualTo(PosException.Kind.BLOCKED);
        }
        assertThat(call(client, "http://8.8.8.8/").kind()).isEqualTo(PosException.Kind.BLOCKED);
        assertThat(call(client, "https://user:pw@8.8.8.8/").kind()).isEqualTo(PosException.Kind.BLOCKED);
    }

    @Test
    void hostnameResolvingToLoopbackIsBlockedAtConnectTime() {
        // Не IP-литерал: проверку делает DNS-резолвер клиента, а не валидация при сохранении.
        RestClient client = PosHttp.build(PosHttp::isPublic, false, Duration.ofSeconds(2), Duration.ofSeconds(2), 1024);
        PosException e = call(client, local("/ok"));
        assertThat(e.kind()).isEqualTo(PosException.Kind.BLOCKED);
        assertThat(e.getMessage()).isEqualTo(PosHttp.BLOCKED);
    }

    @Test
    void redirectsAreNotFollowed() {
        PosException e = call(permissive(1024), local("/redirect"));
        assertThat(e.kind()).isEqualTo(PosException.Kind.BLOCKED);
        assertThat(e.getMessage()).contains("перенаправляет");
        assertThat(secretHit).isFalse();
    }

    @Test
    void responseSizeIsCapped() {
        PosException e = call(permissive(1024), local("/big"));
        assertThat(e.getMessage()).contains("слишком большой");
        assertThat(permissive(1024).get().uri(local("/ok")).retrieve().body(String.class)).isEqualTo("ok");
    }

    @Test
    void unreachableServerIsReportedInRussian() throws Exception {
        int port;
        try (var s = new java.net.ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = s.getLocalPort();
        }
        PosException e = call(permissive(1024), "http://localhost:" + port + "/");
        assertThat(e.kind()).isEqualTo(PosException.Kind.UNREACHABLE);
        assertThat(e.getMessage()).isEqualTo("Сервер кассы не отвечает");
    }
}
