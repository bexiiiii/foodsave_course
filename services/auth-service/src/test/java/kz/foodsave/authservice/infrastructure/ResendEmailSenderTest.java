package kz.foodsave.authservice.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ResendEmailSenderTest {

    @Test
    void invitationHtmlEscapesPartnerNameAndPutsLinkIntoHref() {
        String html = ResendEmailSender.staffInvitationHtml("Кофе <script>\"&",
                "Менеджер", "https://partner.foodsave.kz/invite/abc?x=1&y=2");

        assertThat(html).contains("Вас пригласили в команду «Кофе &lt;script&gt;&quot;&amp;» в FoodSave");
        assertThat(html).doesNotContain("<script>");
        assertThat(html).contains("href=\"https://partner.foodsave.kz/invite/abc?x=1&amp;y=2\"");
        assertThat(html).contains("Принять приглашение");
        assertThat(html).contains("Менеджер");
        assertThat(html).contains("72 часа");
    }

    @Test
    void dryRunDoesNotFailButBadLinkDoes() {
        ResendEmailSender sender = new ResendEmailSender(new ObjectMapper(), "", "FoodSave",
                "no-reply@foodsave.kz", true);

        assertThatCode(() -> sender.sendStaffInvitation("cook@example.kz", "Пекарня", "Сотрудник",
                "https://partner.foodsave.kz/invite/abc")).doesNotThrowAnyException();
        assertThatThrownBy(() -> sender.sendStaffInvitation("cook@example.kz", "Пекарня", "Сотрудник",
                "javascript:alert(1)")).isInstanceOf(FoodSaveException.class);
    }
}
