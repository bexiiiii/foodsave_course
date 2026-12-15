package kz.foodsave.adminplatform.application;

import kz.foodsave.adminplatform.domain.IntegrationStatus;
import kz.foodsave.adminplatform.domain.Repositories.IntegrationStatusRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

/** Integration Center (screen 118): снимок состояния POS/Payment/Push. */
@Service
@Transactional
public class IntegrationStatusService {

    private final IntegrationStatusRepository repo;

    public IntegrationStatusService(IntegrationStatusRepository repo) {
        this.repo = repo;
    }

    public IntegrationStatus upsert(String section, String name, String status, String detail) {
        IntegrationStatus s = repo.findBySectionAndName(section, name).orElse(null);
        if (s == null) {
            s = new IntegrationStatus(section, name, status, detail);
        } else {
            s.update(status, detail);
        }
        return repo.save(s);
    }

    @Transactional(readOnly = true)
    public Map<String, List<IntegrationStatus>> overview() {
        return Map.of(
                "POS", repo.findBySection("POS"),
                "PAYMENT", repo.findBySection("PAYMENT"),
                "PUSH", repo.findBySection("PUSH"));
    }
}
