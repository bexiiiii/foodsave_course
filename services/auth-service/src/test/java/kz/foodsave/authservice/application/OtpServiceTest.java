package kz.foodsave.authservice.application;

import kz.foodsave.authservice.config.AuthProperties;
import kz.foodsave.authservice.infrastructure.ResendEmailSender;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OtpServiceTest {

    private static final String PHONE = "+77001234567";
    private static final String EMAIL = "user@example.com";

    private final Map<String, String> store = new HashMap<>();
    private OtpService otp;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(anyString())).thenAnswer(i -> store.get(i.getArgument(0, String.class)));
        when(ops.increment(anyString())).thenAnswer(i -> {
            long next = Long.parseLong(store.getOrDefault(i.getArgument(0, String.class), "0")) + 1;
            store.put(i.getArgument(0), Long.toString(next));
            return next;
        });
        org.mockito.Mockito.doAnswer(i -> { store.put(i.getArgument(0), i.getArgument(1)); return null; })
                .when(ops).set(anyString(), anyString(), any(Duration.class));
        when(redis.delete(anyString())).thenAnswer(i -> store.remove(i.getArgument(0, String.class)) != null);
        AuthProperties props = new AuthProperties(null,
                new AuthProperties.Otp(6, Duration.ofMinutes(5), 100, Duration.ofMinutes(5)), null, null);
        otp = new OtpService(redis, mock(SmsSender.class), mock(ResendEmailSender.class), props);
    }

    private String issuedCode() {
        otp.sendOtp(PHONE, EMAIL, "ru");
        return store.get("foodsave:otp:code:" + PHONE).split("\\|")[0];
    }

    private static String wrong(String code) {
        return code.equals("000000") ? "111111" : "000000";
    }

    @Test
    void rightCodeAfterAFewMistakesStillWorks() {
        String code = issuedCode();
        for (int i = 0; i < OtpService.MAX_WRONG_CODES - 1; i++) assertThat(otp.verifyOtp(PHONE, EMAIL, wrong(code))).isFalse();
        assertThat(otp.verifyOtp(PHONE, EMAIL, code)).isTrue();
    }

    @Test
    void codeBurnsAfterTooManyWrongGuesses() {
        String code = issuedCode();
        for (int i = 0; i < OtpService.MAX_WRONG_CODES; i++) assertThat(otp.verifyOtp(PHONE, EMAIL, wrong(code))).isFalse();
        // Последняя неверная попытка сжигает код: даже верный больше не принимается.
        assertThatThrownBy(() -> otp.verifyOtp(PHONE, EMAIL, code))
                .isInstanceOf(FoodSaveException.class).hasFieldOrPropertyWithValue("code", "OTP_EXPIRED");
    }

    @Test
    void newCodeResetsTheCounter() {
        String first = issuedCode();
        for (int i = 0; i < OtpService.MAX_WRONG_CODES - 1; i++) otp.verifyOtp(PHONE, EMAIL, wrong(first));
        String second = issuedCode();
        assertThat(otp.verifyOtp(PHONE, EMAIL, wrong(second))).isFalse();
        assertThat(otp.verifyOtp(PHONE, EMAIL, second)).isTrue();
    }
}
