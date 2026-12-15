package kz.foodsave.partnerservice.application;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Query;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Кто из заведений прямо сейчас закрыт: выключен приём заказов, выходной
 * или вне графика. Одна формула на всех — карточка заведения, список и
 * карта, плашка «закрыто» у бокса должны говорить одно и то же.
 */
@Service
public class OpenStatusService {

    @PersistenceContext
    private EntityManager em;

    @Transactional(readOnly = true)
    public List<UUID> closedAmong(Collection<UUID> ids) {
        if (ids.isEmpty()) return List.of();
        Query q = em.createNativeQuery("""
                        SELECT p.id FROM partners.partners p
                        WHERE p.id IN (:ids) AND (
                          EXISTS (SELECT 1 FROM partners.partner_availability pa
                                  WHERE pa.partner_id = p.id AND pa.accepting_orders = FALSE
                                    AND (pa.temp_close_until IS NULL OR pa.temp_close_until > now()))
                          OR EXISTS (SELECT 1 FROM partners.partner_holidays ph
                                     WHERE ph.partner_id = p.id
                                       AND ph.holiday_date = (now() AT TIME ZONE 'Asia/Almaty')::date
                                       AND (ph.closed = TRUE OR ph.open_time IS NULL OR ph.close_time IS NULL
                                            OR NOT ((ph.open_time < ph.close_time
                                                     AND (now() AT TIME ZONE 'Asia/Almaty')::time >= ph.open_time
                                                     AND (now() AT TIME ZONE 'Asia/Almaty')::time < ph.close_time)
                                                 OR (ph.open_time > ph.close_time
                                                     AND ((now() AT TIME ZONE 'Asia/Almaty')::time >= ph.open_time
                                                          OR (now() AT TIME ZONE 'Asia/Almaty')::time < ph.close_time)))))
                          OR EXISTS (SELECT 1 FROM partners.partner_hours h
                                     WHERE h.partner_id = p.id
                                       AND h.day_of_week = EXTRACT(ISODOW FROM now() AT TIME ZONE 'Asia/Almaty')::smallint
                                       AND NOT EXISTS (SELECT 1 FROM partners.partner_holidays ph2
                                                       WHERE ph2.partner_id = p.id
                                                         AND ph2.holiday_date = (now() AT TIME ZONE 'Asia/Almaty')::date)
                                       AND (h.working = FALSE OR h.open_time IS NULL OR h.close_time IS NULL
                                            OR NOT ((h.open_time < h.close_time
                                                     AND (now() AT TIME ZONE 'Asia/Almaty')::time >= h.open_time
                                                     AND (now() AT TIME ZONE 'Asia/Almaty')::time < h.close_time)
                                                 OR (h.open_time > h.close_time
                                                     AND ((now() AT TIME ZONE 'Asia/Almaty')::time >= h.open_time
                                                          OR (now() AT TIME ZONE 'Asia/Almaty')::time < h.close_time)))))
                        )""");
        q.setParameter("ids", ids);
        @SuppressWarnings("unchecked")
        List<Object> rows = q.getResultList();
        List<UUID> out = new ArrayList<>(rows.size());
        for (Object row : rows) out.add(row instanceof UUID u ? u : UUID.fromString(String.valueOf(row)));
        return out;
    }
}
