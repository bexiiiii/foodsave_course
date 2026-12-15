package kz.foodsave.boxservice.application;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import kz.foodsave.boxservice.domain.Box;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class BoxVisibilityService {

    @PersistenceContext
    private EntityManager em;

    @Transactional(readOnly = true)
    public List<Box> visibleBoxesByPartner(UUID partnerId) {
        @SuppressWarnings("unchecked")
        List<Box> boxes = em.createNativeQuery(
                        "SELECT b.* FROM boxes.boxes b "
                                + "WHERE b.partner_id = :partnerId "
                                + "AND b.hidden = FALSE AND b.status = 'AVAILABLE' "
                                + BoxVisibilitySql.customerVisible("b")
                                + "ORDER BY b.created_at DESC, b.id DESC", Box.class)
                .setParameter("partnerId", partnerId)
                .getResultList();
        return boxes;
    }

    @Transactional(readOnly = true)
    public boolean isVisibleToCustomer(UUID boxId) {
        Boolean visible = (Boolean) em.createNativeQuery(
                        "SELECT EXISTS (SELECT 1 FROM boxes.boxes b "
                                + "WHERE b.id = :id AND b.hidden = FALSE AND b.status = 'AVAILABLE' "
                                + BoxVisibilitySql.customerVisible("b")
                                + ")")
                .setParameter("id", boxId)
                .getSingleResult();
        return Boolean.TRUE.equals(visible);
    }
}
