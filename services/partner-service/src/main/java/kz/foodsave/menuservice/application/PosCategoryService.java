package kz.foodsave.menuservice.application;

import kz.foodsave.menuservice.domain.PosCategoryEntity;
import kz.foodsave.menuservice.domain.PosCategoryRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
@Transactional
public class PosCategoryService {

    private final PosCategoryRepository repo;

    public PosCategoryService(PosCategoryRepository repo) {
        this.repo = repo;
    }

    public PosCategoryEntity upsertFromPos(UUID partnerId, String externalId, String parentExternalId,
                                           String name, int sortOrder, boolean hidden) {
        return repo.findByPartnerIdAndExternalId(partnerId, externalId)
                .map(c -> {
                    c.update(parentExternalId, name, sortOrder, hidden);
                    return c;
                })
                .orElseGet(() -> repo.save(new PosCategoryEntity(
                        partnerId, externalId, parentExternalId, name, sortOrder, hidden)));
    }

    @Transactional(readOnly = true)
    public List<PosCategoryEntity> visibleByPartner(UUID partnerId) {
        return repo.findByPartnerIdAndHiddenFalseOrderBySortOrderAscNameAsc(partnerId);
    }
}
