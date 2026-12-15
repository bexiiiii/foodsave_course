package kz.foodsave.partnerservice.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import kz.foodsave.partnerservice.domain.PartnerStatus;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import org.junit.jupiter.api.Test;

class PartnerAdminControllerStatusTest {

    @Test
    void absentStatusMeansAllStatuses() {
        assertTrue(PartnerAdminController.parseStatuses(null).isEmpty());
        assertTrue(PartnerAdminController.parseStatuses(" ").isEmpty());
    }

    @Test
    void commaListIsCaseInsensitive() {
        assertEquals(Set.of(PartnerStatus.PENDING, PartnerStatus.SUSPENDED),
                PartnerAdminController.parseStatuses("pending, SUSPENDED,"));
    }

    @Test
    void unknownStatusIsBadRequest() {
        assertThrows(FoodSaveException.class, () -> PartnerAdminController.parseStatuses("ACTIVE,BOGUS"));
    }
}
