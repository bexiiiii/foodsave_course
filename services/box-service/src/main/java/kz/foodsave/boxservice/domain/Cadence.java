package kz.foodsave.boxservice.domain;

public enum Cadence {
    DAILY,
    WEEKDAYS,   // по дням недели (weekdays_mask)
    INTERVAL    // каждые N дней (interval_days)
}
