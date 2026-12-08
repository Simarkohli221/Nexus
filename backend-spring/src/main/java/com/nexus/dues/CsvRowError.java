package com.nexus.dues;

/**
 * One invalid CSV row.
 *
 * @param row     the record number in the file, counting the header as 1
 * @param message every problem found in the row, separated by "; "
 */
public record CsvRowError(long row, String message) {
}
