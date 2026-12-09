package com.nexus.application.entity;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/**
 * Maps {@link AnalysisStatus} to the values allowed by ck_application_documents_analysis_status.
 */
@Converter(autoApply = true)
public class AnalysisStatusConverter implements AttributeConverter<AnalysisStatus, String> {

    @Override
    public String convertToDatabaseColumn(AnalysisStatus status) {
        return status == null ? null : status.value();
    }

    @Override
    public AnalysisStatus convertToEntityAttribute(String value) {
        return value == null ? null : AnalysisStatus.fromValue(value)
                .orElseThrow(() -> new IllegalStateException("Unknown analysis status in database: " + value));
    }
}
