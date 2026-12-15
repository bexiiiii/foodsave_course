package kz.foodsave.paymentservice.application;

import kz.foodsave.paymentservice.domain.Repos;
import kz.foodsave.paymentservice.domain.SavedCard;
import kz.foodsave.shared.domain.exception.ConflictException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * Сохранённые карты покупателя.
 *
 * <p>Карта не привязывается отдельным действием: у FreedomPay токен
 * ({@code pg_recurring_profile}) выдаётся только вместе с успешной оплатой,
 * если в неё передали {@code pg_recurring_start}. Поэтому карта появляется
 * в списке после того, как человек ею заплатил и отметил «запомнить карту»,
 * а не до этого.</p>
 *
 * <p>PAN и CVV не хранятся: только токен и маска — этого хватает и на показ
 * в списке, и на повторный платёж.</p>
 */
@Service
public class SavedCardService {

    private static final Logger log = LoggerFactory.getLogger(SavedCardService.class);

    private final Repos.SavedCardRepo cards;

    public SavedCardService(Repos.SavedCardRepo cards) {
        this.cards = cards;
    }

    @Transactional(readOnly = true)
    public List<SavedCard> list(UUID userId) {
        return cards.findByUserIdAndActiveTrueOrderByIsDefaultDescCreatedAtDesc(userId);
    }

    /**
     * Запомнить карту по токену провайдера. Первая карта становится основной.
     *
     * <p>Вызывается платёжным сервисом после успешной оплаты, а не клиентом:
     * токен приходит от провайдера, и подделать его снаружи не должно быть
     * возможности.</p>
     */
    @Transactional
    public SavedCard save(UUID userId, String provider, String providerToken, String brand, String last4,
                          String bin, Short expMonth, Short expYear, String holder, String issuerCountry) {
        var existing = cards.findByUserIdAndProviderToken(userId, providerToken);
        if (existing.isPresent()) {
            // Повторная оплата той же картой — не ошибка, просто нечего добавлять.
            return existing.get();
        }
        boolean isFirst = cards.findByUserIdAndActiveTrueOrderByIsDefaultDescCreatedAtDesc(userId).isEmpty();
        SavedCard card = new SavedCard(userId, provider, providerToken, brand, last4, bin,
                expMonth, expYear, holder, issuerCountry);
        if (isFirst) card.makeDefault();
        SavedCard saved = cards.save(card);
        log.info("card saved user={} brand={} ****{} default={}", userId, brand, last4, isFirst);
        return saved;
    }

    /** Редактирование метаданных (срок действия / держатель). PAN не редактируется. */
    @Transactional
    public SavedCard updateMeta(UUID userId, UUID cardId, Short expMonth, Short expYear, String holder) {
        SavedCard card = owned(userId, cardId);
        card.updateMeta(expMonth, expYear, holder);
        return card;
    }

    @Transactional
    public SavedCard setDefault(UUID userId, UUID cardId) {
        SavedCard target = owned(userId, cardId);
        // снимаем default со всех остальных
        cards.findByUserIdAndActiveTrueOrderByIsDefaultDescCreatedAtDesc(userId).forEach(c -> {
            if (!c.getId().equals(cardId) && c.isDefault()) c.unsetDefault();
        });
        target.makeDefault();
        return target;
    }

    @Transactional
    public void delete(UUID userId, UUID cardId) {
        SavedCard card = owned(userId, cardId);
        boolean wasDefault = card.isDefault();
        card.deactivate();
        if (wasDefault) {
            // назначаем default следующей активной карте
            cards.findByUserIdAndActiveTrueOrderByIsDefaultDescCreatedAtDesc(userId).stream()
                    .filter(SavedCard::isActive)
                    .findFirst()
                    .ifPresent(SavedCard::makeDefault);
        }
    }

    private SavedCard owned(UUID userId, UUID cardId) {
        return cards.findByIdAndUserId(cardId, userId)
                .filter(SavedCard::isActive)
                .orElseThrow(() -> new NotFoundException("SavedCard", cardId.toString()));
    }
}
