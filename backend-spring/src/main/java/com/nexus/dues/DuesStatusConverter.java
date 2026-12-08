package com.nexus.dues;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/**
 * Maps {@link DuesStatus} to the values allowed by ck_dues_status.
 */
@Converter(autoApply = true)
public class DuesStatusConverter implements AttributeConverter<DuesStatus, String> {

    @Override
    public String convertToDatabaseColumn(DuesStatus status) {
        return status == null ? null : status.value();
    }

    @Override
    public DuesStatus convertToEntityAttribute(String value) {
        return value == null ? null : DuesStatus.fromValue(value)
                .orElseThrow(() -> new IllegalStateException("Unknown dues status in database: " + value));
    }
}
