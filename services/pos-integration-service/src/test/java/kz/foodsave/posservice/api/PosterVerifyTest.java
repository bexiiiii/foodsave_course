package kz.foodsave.posservice.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import static org.assertj.core.api.Assertions.assertThat;

class PosterVerifyTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private static String md5(String s) throws Exception {
        byte[] d = MessageDigest.getInstance("MD5").digest(s.getBytes(StandardCharsets.UTF_8));
        return String.format("%032x", new BigInteger(1, d));
    }

    @Test
    void matchesPosterDocumentedFormatWithoutData() throws Exception {
        var root = mapper.readTree("{\"account\":\"cafe\",\"object\":\"product\",\"object_id\":15,\"action\":\"changed\",\"time\":\"1700000000\"}");
        assertThat(PosWebhookController.posterVerify(root, "s3cret"))
                .isEqualTo(md5("cafe;product;15;changed;1700000000;s3cret"));
    }

    @Test
    void includesDataWhenPresent() throws Exception {
        var root = mapper.readTree("{\"account\":\"cafe\",\"object\":\"dish\",\"object_id\":\"7\",\"action\":\"added\",\"data\":\"{\\\"x\\\":1}\",\"time\":\"1700000001\"}");
        assertThat(PosWebhookController.posterVerify(root, "s3cret"))
                .isEqualTo(md5("cafe;dish;7;added;{\"x\":1};1700000001;s3cret"));
    }

    @Test
    void differentSecretGivesDifferentSignature() throws Exception {
        var root = mapper.readTree("{\"account\":\"cafe\",\"object\":\"product\",\"object_id\":\"1\",\"action\":\"changed\",\"time\":\"1\"}");
        assertThat(PosWebhookController.posterVerify(root, "a")).isNotEqualTo(PosWebhookController.posterVerify(root, "b"));
    }
}
