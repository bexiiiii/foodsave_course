package kz.foodsave.geoservice.application;

import kz.foodsave.geoservice.domain.NotifySubscription;
import kz.foodsave.geoservice.domain.NotifySubscriptionRepository;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Service
@Transactional
public class NotifyService {

    /** Больше зон на человека не держим — это «уведомить меня», а не рассылка по городу. */
    private static final int MAX_ZONES = 10;

    private final NotifySubscriptionRepository subs;
    private final GeocodingService geocoding;

    public NotifyService(NotifySubscriptionRepository subs, GeocodingService geocoding) {
        this.subs = subs;
        this.geocoding = geocoding;
    }

    public NotifySubscription subscribe(UUID userId, UUID cityId, BigDecimal lat, BigDecimal lng, int radiusM) {
        List<NotifySubscription> mine = subs.findByUserIdAndActiveTrue(userId);
        // Та же точка уже есть — повторное нажатие не плодит дубликаты зон.
        for (NotifySubscription s : mine) {
            if (s.getLatitude().subtract(lat).abs().compareTo(new BigDecimal("0.0005")) < 0
                    && s.getLongitude().subtract(lng).abs().compareTo(new BigDecimal("0.0005")) < 0) {
                return s;
            }
        }
        if (mine.size() >= MAX_ZONES) {
            throw new FoodSaveException("TOO_MANY_ZONES",
                    "Можно сохранить не больше " + MAX_ZONES + " зон — удалите одну из старых");
        }
        NotifySubscription created = new NotifySubscription(userId, cityId, lat, lng, radiusM);
        created.setAddress(geocoding.reverse(lat.doubleValue(), lng.doubleValue()));
        return subs.save(created);
    }

    @Transactional(readOnly = true)
    public List<NotifySubscription> mySubscriptions(UUID userId) {
        return subs.findByUserIdAndActiveTrue(userId);
    }

    public void unsubscribe(UUID userId, UUID subscriptionId) {
        NotifySubscription s = subs.findById(subscriptionId)
                .orElseThrow(() -> new NotFoundException("NotifySubscription", subscriptionId.toString()));
        if (!s.getUserId().equals(userId)) {
            throw new FoodSaveException("FORBIDDEN", "Not your subscription");
        }
        s.deactivate();
    }
}
