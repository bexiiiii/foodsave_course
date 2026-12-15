package kz.foodsave.partnerservice.domain;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

import java.time.LocalTime;

/**
 * Часы работы — «время на стене» заведения (08:00 по Астане), а не момент времени.
 * С hibernate.jdbc.time_zone=UTC Hibernate сдвигал LocalTime на смещение JVM
 * (Asia/Almaty, −5 ч): в базе оказывалось 03:00, и всё, что читает таблицу напрямую
 * (приложение, синхронизация), показывало неверное время. Через строку и CAST
 * (см. @ColumnTransformer на полях) значение пишется и читается как есть.
 */
@Converter
public class WallClockTimeConverter implements AttributeConverter<LocalTime, String> {

    @Override
    public String convertToDatabaseColumn(LocalTime time) {
        return time == null ? null : time.toString();
    }

    @Override
    public LocalTime convertToEntityAttribute(String raw) {
        return raw == null || raw.isBlank() ? null : LocalTime.parse(raw.trim());
    }
}
