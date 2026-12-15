package kz.foodsave.notificationservice.application;

import kz.foodsave.notificationservice.domain.NotificationTemplate;
import kz.foodsave.notificationservice.domain.Repos;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PushTemplateServiceTest {

    @Mock Repos.TemplateRepo repo;
    @InjectMocks PushTemplateService service;

    private static NotificationTemplate tpl(String locale, String title, String body) {
        return new NotificationTemplate(new NotificationTemplate.Pk("ORDER_READY", locale, "PUSH"), title, body);
    }

    @Test
    void validateRejectsMissingRequiredVariable() {
        assertThatThrownBy(() -> PushTemplateService.validate("PUSH", "Готово", "Заказ {boxTitle} собран",
                Set.of("boxTitle", "orderCode"), Set.of("boxTitle", "orderCode")))
                .isInstanceOf(FoodSaveException.class).hasMessageContaining("{orderCode}");
    }

    @Test
    void validateRejectsUnknownVariableAndStrayBrace() {
        assertThatThrownBy(() -> PushTemplateService.validate("PUSH", "Готово", "{orderCode} {promo}",
                Set.of("orderCode"), Set.of("orderCode")))
                .isInstanceOf(FoodSaveException.class).hasMessageContaining("{promo}");
        assertThatThrownBy(() -> PushTemplateService.validate("PUSH", "Готово", "Код {orderCode",
                Set.of("orderCode"), Set.of()))
                .isInstanceOf(FoodSaveException.class).hasMessageContaining("скобка");
    }

    @Test
    void validateAllowsVariableMovedToTitleAndEmptyTitleOnlyOutsidePush() {
        PushTemplateService.validate("PUSH", "Код {orderCode}", "Заберите {boxTitle}",
                Set.of("boxTitle", "orderCode"), Set.of("boxTitle", "orderCode"));
        PushTemplateService.validate("SMS", null, "Код {orderCode}", Set.of("orderCode"), Set.of("orderCode"));
        assertThatThrownBy(() -> PushTemplateService.validate("PUSH", " ", "Код {orderCode}",
                Set.of("orderCode"), Set.of("orderCode")))
                .isInstanceOf(FoodSaveException.class);
    }

    @Test
    void optionalVariablesAreNotRequired() {
        NotificationTemplate ru = new NotificationTemplate(new NotificationTemplate.Pk("ORDER_CANCELLED", "ru", "PUSH"),
                "Заказ отменён", "{boxTitle} отменён. {reasonText}{refundText}");
        when(repo.findByPk_IdAndPk_Channel("ORDER_CANCELLED", "PUSH")).thenReturn(List.of(ru));
        var view = service.update("ORDER_CANCELLED", "ru", "PUSH", "Отмена", "{boxTitle} отменён", UUID.randomUUID(), "Админ");
        var text = view.locales().get(0);
        assertThat(text.body()).isEqualTo("{boxTitle} отменён");
        assertThat(text.systemBody()).isEqualTo("{boxTitle} отменён. {reasonText}{refundText}");
        assertThat(text.customized()).isTrue();
        assertThat(text.requiredVariables()).containsExactly("boxTitle");
        assertThat(text.updatedByName()).isEqualTo("Админ");
    }

    @Test
    void editKeepsSystemTextAndResetRestoresIt() {
        NotificationTemplate ru = tpl("ru", "Заказ собран", "Код {orderCode}");
        when(repo.findByPk_IdAndPk_Channel("ORDER_READY", "PUSH")).thenReturn(List.of(ru));
        service.update("ORDER_READY", "ru", "PUSH", "Готово!", "Ваш код: {orderCode}", null, null);
        service.update("ORDER_READY", "ru", "PUSH", "Готово!!", "Код {orderCode} — ждём", null, null);
        assertThat(ru.systemBody()).isEqualTo("Код {orderCode}");

        var view = service.reset("ORDER_READY", "ru", "PUSH", null, null);
        assertThat(view.locales().get(0).body()).isEqualTo("Код {orderCode}");
        assertThat(view.locales().get(0).customized()).isFalse();
    }

    @Test
    void newLocaleIsCreatedWithRussianRequiredVariables() {
        NotificationTemplate ru = tpl("ru", "Заказ собран", "Код {orderCode}");
        when(repo.findByPk_IdAndPk_Channel("ORDER_READY", "PUSH")).thenReturn(List.of(ru));
        assertThatThrownBy(() -> service.update("ORDER_READY", "en", "PUSH", "Ready", "Come pick it up", null, null))
                .isInstanceOf(FoodSaveException.class);
        verify(repo, never()).save(any());

        var view = service.update("ORDER_READY", "en", "PUSH", "Ready", "Code {orderCode}", null, null);
        var en = view.locales().stream().filter(l -> l.locale().equals("en")).findFirst().orElseThrow();
        assertThat(en.exists()).isTrue();
        assertThat(en.adminCreated()).isTrue();
        verify(repo).save(any(NotificationTemplate.class));
    }

    @Test
    void unknownLocaleIsRejected() {
        assertThatThrownBy(() -> service.update("ORDER_READY", "de", "PUSH", "x", "y", null, null))
                .isInstanceOf(FoodSaveException.class);
    }
}
