package kz.foodsave.posservice.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import kz.foodsave.posservice.domain.PosCredentials;
import kz.foodsave.posservice.domain.PosCredentialsRepository;
import kz.foodsave.posservice.domain.SyncRunRepository;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PosConnectionServiceTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final UUID partnerId = UUID.randomUUID();
    private PosCredentialsRepository repo;
    private PosConnectionService service;
    private PosSyncService sync;

    @BeforeEach
    void setUp() {
        repo = mock(PosCredentialsRepository.class);
        sync = mock(PosSyncService.class);
        when(sync.adapterNames()).thenReturn(java.util.List.of("iiko", "iiko-rms", "poster", "rkeeper"));
        service = new PosConnectionService(repo, mock(SyncRunRepository.class), sync);
    }

    @Test
    void testConnectionReportsWhyTheCashRegisterRefused() {
        org.mockito.Mockito.doThrow(kz.foodsave.posservice.adapter.PosException.auth("Неверный API-логин"))
                .when(sync).verifyConnection("iiko", "{\"apiLogin\":\"bad\"}");
        assertThatThrownBy(() -> service.testConnection("iiko", "{\"apiLogin\":\"bad\"}"))
                .isInstanceOf(FoodSaveException.class)
                .hasMessage("Неверный API-логин")
                .extracting(e -> ((FoodSaveException) e).getCode()).isEqualTo("POS_AUTH_FAILED");

        org.mockito.Mockito.doThrow(new kz.foodsave.posservice.adapter.PosException(
                        kz.foodsave.posservice.adapter.PosException.Kind.UNREACHABLE, "Сервер кассы не отвечает"))
                .when(sync).verifyConnection("poster", "{\"token\":\"1:x\"}");
        assertThatThrownBy(() -> service.testConnection("poster", "{\"token\":\"1:x\"}"))
                .hasMessage("Сервер кассы не отвечает");

        assertThat(service.testConnection("iiko", "{\"apiLogin\":\"good\"}")).isTrue();
    }

    private void stored(String adapter, String json) {
        when(repo.findById(partnerId)).thenReturn(Optional.of(new PosCredentials(partnerId, adapter, json)));
    }

    private JsonNode merge(String adapter, String json) throws Exception {
        return mapper.readTree(service.mergeWithStored(partnerId, adapter, json));
    }

    @Test
    void blankSecretKeepsStoredWhenDestinationUnchanged() throws Exception {
        stored("rkeeper", "{\"baseUrl\":\"https://rk.cafe.kz\",\"login\":\"fs\",\"password\":\"old-secret\"}");
        JsonNode out = merge("rkeeper", "{\"baseUrl\":\"https://rk.cafe.kz\",\"login\":\"fs\",\"password\":\"\"}");
        assertThat(out.path("password").asText()).isEqualTo("old-secret");
    }

    @Test
    void newSecretReplacesStored() throws Exception {
        stored("poster", "{\"token\":\"old\",\"account_name\":\"cafe\"}");
        JsonNode out = merge("poster", "{\"token\":\"new\",\"account_name\":\"cafe\"}");
        assertThat(out.path("token").asText()).isEqualTo("new");
    }

    @Test
    void changedDestinationWithoutSecretsIsRejected() {
        stored("rkeeper", "{\"baseUrl\":\"https://rk.cafe.kz\",\"login\":\"fs\",\"password\":\"old-secret\"}");
        assertThatThrownBy(() -> merge("rkeeper", "{\"baseUrl\":\"https://evil.example\",\"login\":\"fs\"}"))
                .isInstanceOf(FoodSaveException.class)
                .hasMessage("При смене адреса введите ключи заново");
        stored("poster", "{\"token\":\"old\",\"account_name\":\"cafe\"}");
        assertThatThrownBy(() -> merge("poster", "{\"account_name\":\"other\"}"))
                .isInstanceOf(FoodSaveException.class);
    }

    @Test
    void changedDestinationWithSecretsIsAccepted() throws Exception {
        stored("rkeeper", "{\"baseUrl\":\"https://rk.cafe.kz\",\"login\":\"fs\",\"password\":\"old-secret\"}");
        JsonNode out = merge("rkeeper", "{\"baseUrl\":\"https://rk2.cafe.kz\",\"login\":\"fs\",\"password\":\"new\"}");
        assertThat(out.path("password").asText()).isEqualTo("new");
        assertThat(out.path("baseUrl").asText()).isEqualTo("https://rk2.cafe.kz");
    }

    @Test
    void otherAdapterIgnoresStoredSecrets() throws Exception {
        stored("poster", "{\"token\":\"old\"}");
        JsonNode out = merge("iiko", "{\"apiLogin\":\"key\",\"organizationId\":\"\"}");
        assertThat(out.has("token")).isFalse();
        assertThat(out.has("organizationId")).isFalse();
    }

    @Test
    void destinationMustBePublicHttps() {
        for (String url : new String[]{"http://8.8.8.8", "https://127.0.0.1", "https://10.0.0.5",
                "https://169.254.169.254", "https://192.168.1.1", "https://[::1]", "https://[fd00::1]",
                "https://[::ffff:10.0.0.1]", "https://user@8.8.8.8", "ftp://8.8.8.8"}) {
            assertThatThrownBy(() -> service.validateDestination("rkeeper", "{\"baseUrl\":\"" + url + "\"}"))
                    .as(url).isInstanceOf(FoodSaveException.class);
        }
        service.validateDestination("rkeeper", "{\"baseUrl\":\"https://8.8.8.8:443\"}");
        assertThatThrownBy(() -> service.validateDestination("poster", "{\"account_name\":\"evil.com/x\"}"))
                .isInstanceOf(FoodSaveException.class);
    }

    @Test
    void masksSecretsOnly() throws Exception {
        PosCredentials c = new PosCredentials(partnerId, "rkeeper",
                "{\"baseUrl\":\"https://rk.cafe.kz\",\"password\":\"supersecret1234\",\"token\":\"short\"}");
        var masked = service.maskedFields(c);
        assertThat(masked.get("baseUrl")).isEqualTo("https://rk.cafe.kz");
        assertThat(masked.get("password")).isEqualTo("****1234");
        assertThat(masked.get("token")).isEqualTo("****");
        assertThat(PosConnectionService.isPublic(InetAddress.getByName("100.64.0.1"))).isFalse();
    }
}
