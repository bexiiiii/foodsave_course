package kz.foodsave.notificationservice.application;

import kz.foodsave.notificationservice.domain.PartnerNotificationSetting;
import kz.foodsave.notificationservice.domain.Repos;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
@Transactional
public class PartnerSettingsService {

    private final Repos.PartnerNotificationSettingRepo repo;

    public PartnerSettingsService(Repos.PartnerNotificationSettingRepo repo) {
        this.repo = repo;
    }

    @Transactional(readOnly = true)
    public List<PartnerNotificationSetting> matrix(UUID partnerId) {
        return repo.findByPartnerId(partnerId);
    }

    public PartnerNotificationSetting set(UUID partnerId, String eventType, String channel, boolean enabled) {
        var key = new PartnerNotificationSetting.Key(partnerId, eventType, channel);
        PartnerNotificationSetting s = repo.findById(key).orElse(null);
        if (s == null) {
            s = new PartnerNotificationSetting(partnerId, eventType, channel, enabled);
        } else {
            s.setEnabled(enabled);
        }
        return repo.save(s);
    }

    @Transactional(readOnly = true)
    public boolean isEnabled(UUID partnerId, String eventType, String channel) {
        return repo.findById(new PartnerNotificationSetting.Key(partnerId, eventType, channel))
                .map(PartnerNotificationSetting::isEnabled)
                .orElse(true);   // по умолчанию включено
    }
}
