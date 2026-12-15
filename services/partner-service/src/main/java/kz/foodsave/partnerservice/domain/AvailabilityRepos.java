package kz.foodsave.partnerservice.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public final class AvailabilityRepos {

    private AvailabilityRepos() {}

    public interface AvailabilityRepo extends JpaRepository<PartnerAvailability, UUID> {}

    public interface HoursRepo extends JpaRepository<PartnerHours, PartnerHours.Key> {
        List<PartnerHours> findByPartnerIdOrderByDayOfWeekAsc(UUID partnerId);

        /**
         * Часы как строки. Через LocalTime драйвер сдвигает значение на часовой
         * пояс JVM — 09:00 в базе приходило как 15:00, — а у типа time зоны нет.
         */
        @org.springframework.data.jpa.repository.Query(value = """
                SELECT day_of_week AS dayOfWeek,
                       working,
                       to_char(open_time, 'HH24:MI') AS openTime,
                       to_char(close_time, 'HH24:MI') AS closeTime
                FROM partners.partner_hours
                WHERE partner_id = :partnerId
                ORDER BY day_of_week
                """, nativeQuery = true)
        List<HoursRow> findRawByPartner(
                @org.springframework.data.repository.query.Param("partnerId") UUID partnerId);

        /** То же для списка заведений одним запросом (карта и «рядом»), по дням недели. */
        @org.springframework.data.jpa.repository.Query(value = """
                SELECT partner_id AS partnerId,
                       day_of_week AS dayOfWeek,
                       working,
                       to_char(open_time, 'HH24:MI') AS openTime,
                       to_char(close_time, 'HH24:MI') AS closeTime
                FROM partners.partner_hours
                WHERE partner_id IN (:partnerIds)
                ORDER BY partner_id, day_of_week
                """, nativeQuery = true)
        List<PartnerHoursRow> findRawByPartners(
                @org.springframework.data.repository.query.Param("partnerIds") java.util.Collection<UUID> partnerIds);

        interface HoursRow {
            short getDayOfWeek();
            boolean getWorking();
            String getOpenTime();
            String getCloseTime();
        }

        interface PartnerHoursRow extends HoursRow {
            UUID getPartnerId();
        }
    }

    public interface HolidayRepo extends JpaRepository<PartnerHoliday, UUID> {
        List<PartnerHoliday> findByPartnerIdOrderByHolidayDateAsc(UUID partnerId);
    }
}
