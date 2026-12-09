package com.nexus.application.entity;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/**
 * Maps {@link ApplicationStatus} to the values allowed by ck_applications_status.
 */
@Converter(autoApply = true)
public class ApplicationStatusConverter implements AttributeConverter<ApplicationStatus, String> {

    @Override
    public String convertToDatabaseColumn(ApplicationStatus status) {
        return status == null ? null : status.value();
    }

    @Override
    public ApplicationStatus convertToEntityAttribute(String value) {
        return value == null ? null : ApplicationStatus.fromValue(value)
                .orElseThrow(() -> new IllegalStateException("Unknown application status in database: " + value));
    }
}
