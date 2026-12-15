package kz.foodsave.partnerservice.application;

import kz.foodsave.partnerservice.domain.AvailabilityRepos.AvailabilityRepo;
import kz.foodsave.partnerservice.domain.AvailabilityRepos.HolidayRepo;
import kz.foodsave.partnerservice.domain.AvailabilityRepos.HoursRepo;
import kz.foodsave.partnerservice.domain.PartnerAvailability;
import kz.foodsave.partnerservice.domain.PartnerHoliday;
import kz.foodsave.partnerservice.domain.PartnerHours;
import kz.foodsave.shared.messaging.EventPublisher;
import kz.foodsave.shared.messaging.RabbitExchanges;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Availability / Service Hours Control (screen 12). */
@Service
@Transactional
public class AvailabilityService {

    private final AvailabilityRepo availability;
    private final HoursRepo hours;
    private final HolidayRepo holidays;
    private final EventPublisher events;

    public AvailabilityService(AvailabilityRepo availability, HoursRepo hours,
                               HolidayRepo holidays, EventPublisher events) {
        this.availability = availability;
        this.hours = hours;
        this.holidays = holidays;
        this.events = events;
    }

    @Transactional(readOnly = true)
    public PartnerAvailability state(UUID partnerId) {
        return availability.findById(partnerId).orElseGet(() -> new PartnerAvailability(partnerId));
    }

    public PartnerAvailability setAccepting(UUID partnerId, boolean accepting) {
        PartnerAvailability a = availability.findById(partnerId).orElseGet(() -> new PartnerAvailability(partnerId));
        a.setAcceptingOrders(accepting);
        availability.save(a);
        publishChanged(partnerId, accepting);
        return a;
    }

    public PartnerAvailability tempClose(UUID partnerId, String reason, Instant until) {
        PartnerAvailability a = availability.findById(partnerId).orElseGet(() -> new PartnerAvailability(partnerId));
        a.tempClose(reason, until);
        availability.save(a);
        publishChanged(partnerId, false);
        return a;
    }

    @Transactional(readOnly = true)
    public List<PartnerHours> hoursOf(UUID partnerId) {
        return hours.findByPartnerIdOrderByDayOfWeekAsc(partnerId);
    }

    public PartnerHours setHours(UUID partnerId, short dow, boolean working, LocalTime open, LocalTime close) {
        PartnerHours h = hours.findById(new PartnerHours.Key(partnerId, dow))
                .orElseGet(() -> new PartnerHours(partnerId, dow, working, open, close));
        h.set(working, open, close);
        return hours.save(h);
    }

    /** Скопировать часы одного дня на все 7 дней. */
    public void copyToAllDays(UUID partnerId, boolean working, LocalTime open, LocalTime close) {
        for (short d = 1; d <= 7; d++) {
            setHours(partnerId, d, working, open, close);
        }
    }

    @Transactional(readOnly = true)
    public List<PartnerHoliday> holidaysOf(UUID partnerId) {
        return holidays.findByPartnerIdOrderByHolidayDateAsc(partnerId);
    }

    public PartnerHoliday addHoliday(UUID partnerId, LocalDate date, boolean closed, LocalTime open, LocalTime close) {
        return holidays.save(new PartnerHoliday(partnerId, date, closed, open, close));
    }

    /** Удаляет только свой день: id чужого заведения не трогаем (раньше удалялся любой). */
    public void removeHoliday(UUID partnerId, UUID holidayId) {
        holidays.findById(holidayId)
                .filter(h -> partnerId.equals(h.getPartnerId()))
                .ifPresent(holidays::delete);
    }

    private void publishChanged(UUID partnerId, boolean accepting) {
        events.publish(RabbitExchanges.PARTNER_EVENTS, "partner.availability.changed",
                Map.of("partnerId", partnerId.toString(), "acceptingOrders", String.valueOf(accepting)),
                "PARTNER_AVAILABILITY_CHANGED");
    }
}
