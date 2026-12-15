package kz.foodsave.partnerservice.api.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import kz.foodsave.partnerservice.domain.PartnerApplication;
import kz.foodsave.partnerservice.domain.PartnerApplicationDetails;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

public final class PartnerApplicationDtos {

    private PartnerApplicationDtos() {}

    /** Публичная форма «Подключить заведение». */
    public record SubmitRequest(
            @NotBlank @Size(min = 2, max = 160) String name,
            @NotBlank @Size(max = 100) String categorySlug,
            @NotNull UUID cityId,
            @Size(max = 120) String cityName,
            @NotBlank @Size(min = 3, max = 500) String address,
            @NotNull @DecimalMin("-90") @DecimalMax("90") BigDecimal latitude,
            @NotNull @DecimalMin("-180") @DecimalMax("180") BigDecimal longitude,
            /** Общие часы (или часы первого рабочего дня). close раньше open — работа через полночь. */
            @NotNull LocalTime openingTime,
            @NotNull LocalTime closingTime,
            @NotBlank @Size(max = 100) String ownerFirstName,
            @NotBlank @Size(max = 100) String ownerLastName,
            @NotBlank @Email @Size(max = 255) String email,
            @NotBlank @Pattern(regexp = "^[+0-9()\\-\\s]{10,20}$", message = "Неверный формат телефона") String phone,
            /** Пароль владельца: уходит только в Keycloak. */
            @NotBlank @Size(min = 8, max = 128) String password,
            /** Описание заведения от заявителя. */
            @Size(max = 1000) String comment,
            @Size(max = 5) String locale,
            @Size(max = 32) String source,
            /** Ловушка для ботов: поле скрыто от людей и должно прийти пустым. */
            String website,
            /** Кухни — слаги из GET /catalog/categories?kind=DISH; незнакомые отбрасываются. */
            @Size(max = 10) List<@NotBlank @Size(max = 100) String> cuisineSlugs,
            /** Рабочие дни ISO: 1=Пн … 7=Вс, без повторов. Не передан — каждый день. */
            @Size(max = 7) List<@NotNull @Min(1) @Max(7) Integer> workingDays,
            /** Часы по дням, когда они отличаются от openingTime/closingTime. */
            @Size(max = 7) List<@NotNull @Valid DayHours> schedule,
            @Size(max = 255) String legalName,
            /** Пустая строка — как не переданный. */
            @Pattern(regexp = "^$|^\\d{12}$", message = "БИН/ИИН — 12 цифр") String bin,
            /** Форма собственности: «ИП», «ТОО»… */
            @Size(max = 50) String ownershipType,
            /** Основная кухня — один из cuisineSlugs; не передана — первая из списка. */
            @Size(max = 100) String mainCuisineSlug
    ) {
        /** Прежняя форма запроса — без основной кухни. */
        public SubmitRequest(String name, String categorySlug, UUID cityId, String cityName, String address,
                             BigDecimal latitude, BigDecimal longitude, LocalTime openingTime, LocalTime closingTime,
                             String ownerFirstName, String ownerLastName, String email, String phone,
                             String password, String comment, String locale, String source, String website,
                             List<String> cuisineSlugs, List<Integer> workingDays, List<DayHours> schedule,
                             String legalName, String bin, String ownershipType) {
            this(name, categorySlug, cityId, cityName, address, latitude, longitude, openingTime, closingTime,
                    ownerFirstName, ownerLastName, email, phone, password, comment, locale, source, website,
                    cuisineSlugs, workingDays, schedule, legalName, bin, ownershipType, null);
        }

        /** Пароль не попадает в логи через toString записи. */
        @Override
        public String toString() {
            return "SubmitRequest[name=" + name + ", cityId=" + cityId + "]";
        }
    }

    /** Часы одного дня недели (ISO: 1=Пн … 7=Вс). close раньше open — работа через полночь. */
    public record DayHours(
            @NotNull @Min(1) @Max(7) Integer day,
            @NotNull LocalTime open,
            @NotNull LocalTime close
    ) {
        static DayHours from(PartnerApplicationDetails.DayHours h) {
            return new DayHours(h.day(), parseTime(h.open()), parseTime(h.close()));
        }

        private static LocalTime parseTime(String v) {
            return v == null || v.isBlank() ? null : LocalTime.parse(v);
        }
    }

    public record SubmitResponse(UUID id, String status) {}

    /**
     * «Принять»: администратор может поправить поля заявки перед созданием
     * заведения. Не переданное поле берётся из заявки.
     */
    public record ApproveRequest(
            @Size(max = 255) String name,
            UUID cityId,
            @Size(max = 100) String categorySlug,
            @Size(max = 500) String address,
            @DecimalMin("-90") @DecimalMax("90") BigDecimal latitude,
            @DecimalMin("-180") @DecimalMax("180") BigDecimal longitude,
            LocalTime openingTime,
            LocalTime closingTime,
            /** «Сразу в продажу»: true — ACTIVE, false — останется на модерации. */
            Boolean activate
    ) {}

    public record RejectRequest(@NotBlank @Size(min = 3, max = 500) String reason) {}

    public record StatusRequest(@NotNull PartnerApplication.Status status) {}

    public record ApplicationResponse(
            UUID id, String name, String categorySlug, UUID cityId, String cityName,
            String address, BigDecimal latitude, BigDecimal longitude,
            LocalTime openingTime, LocalTime closingTime,
            String ownerFirstName, String ownerLastName, String email, String phone,
            String comment, String status, String rejectReason, UUID partnerId,
            boolean hasOwnerAccount,
            String source, Instant statusChangedAt, Instant createdAt,
            List<String> cuisineSlugs, List<Integer> workingDays, List<DayHours> schedule,
            String legalName, String bin, String ownershipType
    ) {
        public static ApplicationResponse from(PartnerApplication a) {
            PartnerApplicationDetails d = a.getDetails();
            return new ApplicationResponse(a.getId(), a.getName(), a.getCategorySlug(), a.getCityId(),
                    a.getCityName(), a.getAddress(), a.getLatitude(), a.getLongitude(),
                    a.getOpeningTime(), a.getClosingTime(), a.getOwnerFirstName(), a.getOwnerLastName(),
                    a.getEmail(), a.getPhone(), a.getComment(), a.getStatus(), a.getRejectReason(),
                    a.getPartnerId(), a.getOwnerKeycloakUserId() != null, a.getSource(),
                    a.getStatusChangedAt(), a.getCreatedAt(),
                    d.cuisineSlugs(), d.workingDays(),
                    d.schedule().stream().map(DayHours::from).toList(),
                    d.legalName(), d.bin(), d.ownershipType());
        }
    }
}
