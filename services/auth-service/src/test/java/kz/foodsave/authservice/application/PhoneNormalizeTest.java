package kz.foodsave.authservice.application;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** Вход по телефону: номер в любом виде совпадает с тем, как он сохранён (+77001234567). */
class PhoneNormalizeTest {

    @Test
    void kazakhNumbersInAnyFormatBecomePlusSeven() {
        assertEquals("+77001234567", KeycloakTokenService.normalizePhone("+7 700 123 45 67"));
        assertEquals("+77001234567", KeycloakTokenService.normalizePhone("8 (700) 123-45-67"));
        assertEquals("+77001234567", KeycloakTokenService.normalizePhone("87001234567"));
        assertEquals("+77001234567", KeycloakTokenService.normalizePhone("7001234567"));
        assertEquals("+77001234567", KeycloakTokenService.normalizePhone("+77001234567"));
    }

    @Test
    void nonPhonesStayAsTyped() {
        assertEquals("support-123", KeycloakTokenService.normalizePhone(" support-123 "));
        assertEquals("12345", KeycloakTokenService.normalizePhone("12345"));
    }
}
