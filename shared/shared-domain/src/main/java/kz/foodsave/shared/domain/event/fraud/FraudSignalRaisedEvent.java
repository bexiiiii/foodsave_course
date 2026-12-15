package kz.foodsave.shared.domain.event.fraud;

/** Сигнал антифрода поднят выше порога, за которым дежурный должен посмотреть сам. */
public record FraudSignalRaisedEvent(
        String subjectType,
        String subjectId,
        String reason,
        int score
) {}
