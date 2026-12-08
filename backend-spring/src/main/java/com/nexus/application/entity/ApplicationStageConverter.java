package com.nexus.application.entity;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/**
 * Maps {@link ApplicationStage} to the values allowed by ck_applications_stage.
 */
@Converter(autoApply = true)
public class ApplicationStageConverter implements AttributeConverter<ApplicationStage, String> {

    @Override
    public String convertToDatabaseColumn(ApplicationStage stage) {
        return stage == null ? null : stage.value();
    }

    @Override
    public ApplicationStage convertToEntityAttribute(String value) {
        return value == null ? null : ApplicationStage.fromValue(value)
                .orElseThrow(() -> new IllegalStateException("Unknown application stage in database: " + value));
    }
}
