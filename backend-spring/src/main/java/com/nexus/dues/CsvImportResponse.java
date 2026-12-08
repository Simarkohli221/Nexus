package com.nexus.dues;

/**
 * Result of a successful CSV import. {@code message} and {@code count} are the Node fields.
 *
 * @param count     rows applied (created + updated + unchanged)
 * @param created   students who had no dues record before
 * @param updated   students whose amounts changed
 * @param unchanged students whose amounts were already the same
 */
public record CsvImportResponse(String message, int count, int created, int updated, int unchanged) {
}
