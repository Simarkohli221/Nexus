package com.nexus.dues;

import com.nexus.common.exception.ApiException;
import com.nexus.common.id.ObjectIdGenerator;
import com.nexus.common.web.AuthenticatedUser;
import com.nexus.user.EmailNormalizer;
import com.nexus.user.Role;
import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.sql.Array;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * Bulk dues import for lab staff ({@code POST /api/csv/upload}).
 *
 * <p>The file is validated completely before anything is written, and the import is
 * all-or-nothing: if any row is invalid, no dues change and every problem is reported with
 * its row number. Columns (case, spaces and underscores ignored): {@code studentId} and/or
 * {@code email} to identify the student, and {@code libraryDue}, {@code labDue},
 * {@code feesDue}. Other columns, such as a name, are ignored.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CsvDuesImportService {

    static final int MAX_ROWS = 5000;
    static final int MAX_LISTED_ERRORS = 100;

    private static final String STUDENT_ID = "studentId";
    private static final String EMAIL = "email";
    private static final List<String> AMOUNT_COLUMNS = List.of("libraryDue", "labDue", "feesDue");
    private static final Map<String, String> KNOWN_COLUMNS = Map.of(
            "studentid", STUDENT_ID, "email", EMAIL,
            "librarydue", "libraryDue", "labdue", "labDue", "feesdue", "feesDue");

    private final DuesService duesService;
    private final JdbcTemplate jdbc;

    @Transactional
    public CsvImportResponse importDues(AuthenticatedUser caller, MultipartFile file) {
        if (caller.role() != Role.LAB) {
            throw ApiException.forbidden("Only lab can upload CSV");
        }
        if (file == null || file.isEmpty()) {
            throw ApiException.badRequest("No file uploaded");
        }
        List<CSVRecord> records = parse(decode(file));
        if (records.isEmpty()) {
            throw ApiException.badRequest("CSV file is empty");
        }
        Map<String, Integer> columns = readHeader(records.get(0));
        List<CSVRecord> data = records.subList(1, records.size()).stream().filter(r -> !isBlank(r)).toList();
        if (data.isEmpty()) {
            throw ApiException.badRequest("CSV has no data rows");
        }
        if (data.size() > MAX_ROWS) {
            throw ApiException.badRequest("CSV has more than " + MAX_ROWS + " rows");
        }

        List<ParsedRow> rows = new ArrayList<>();
        // Sorted by row number, so the listed errors (capped) are the first ones in the file.
        Map<Long, List<String>> problems = new TreeMap<>();
        for (CSVRecord record : data) {
            rows.add(parseRow(record, columns, problems));
        }
        resolveStudents(rows, problems);
        rejectDuplicates(rows, problems);

        if (!problems.isEmpty()) {
            List<CsvRowError> errors = problems.entrySet().stream()
                    .limit(MAX_LISTED_ERRORS)
                    .map(e -> new CsvRowError(e.getKey(), String.join("; ", e.getValue())))
                    .toList();
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("invalidRows", problems.size());
            details.put("errors", errors);
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "CSV has " + problems.size() + " invalid row(s); no dues were changed", details);
        }

        // Lock rows in a fixed order so concurrent imports cannot deadlock each other.
        rows.sort(Comparator.comparing(ParsedRow::studentId));
        int created = 0;
        int updated = 0;
        int unchanged = 0;
        for (ParsedRow row : rows) {
            LockedDues locked = duesService.lockOrCreate(row.studentId());
            Dues dues = locked.dues();
            if (!locked.created() && dues.hasAmounts(row.library(), row.lab(), row.fees())) {
                unchanged++;
                continue;
            }
            dues.setAmounts(row.library(), row.lab(), row.fees());
            if (locked.created()) {
                created++;
            } else {
                updated++;
            }
        }
        log.info("CSV dues import by {}: {} rows ({} created, {} updated, {} unchanged)",
                caller.id(), rows.size(), created, updated, unchanged);
        return new CsvImportResponse("CSV uploaded and dues updated", rows.size(), created, updated, unchanged);
    }

    // --- parsing ----------------------------------------------------------------------

    private static String decode(MultipartFile file) {
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException ex) {
            throw ApiException.badRequest("CSV must be UTF-8 encoded text");
        }
        if (text.indexOf('\0') >= 0) {
            throw ApiException.badRequest("CSV must be UTF-8 encoded text");
        }
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }

    private static List<CSVRecord> parse(String text) {
        CSVFormat format = CSVFormat.DEFAULT.builder().setIgnoreEmptyLines(true).get();
        try (CSVParser parser = CSVParser.parse(new StringReader(text), format)) {
            List<CSVRecord> records = new ArrayList<>();
            for (CSVRecord record : parser) {
                records.add(record);
                if (records.size() > MAX_ROWS + 1) {
                    throw ApiException.badRequest("CSV has more than " + MAX_ROWS + " rows");
                }
            }
            return records;
        } catch (IOException | UncheckedIOException | IllegalStateException ex) {
            throw ApiException.badRequest("Malformed CSV: unbalanced quotes or stray characters");
        }
    }

    /** Maps each known column to its index; rejects duplicate or missing required columns. */
    private static Map<String, Integer> readHeader(CSVRecord header) {
        Map<String, Integer> columns = new HashMap<>();
        for (int i = 0; i < header.size(); i++) {
            String key = header.get(i).trim().replaceAll("[\\s_]", "").toLowerCase(Locale.ROOT);
            String column = KNOWN_COLUMNS.get(key);
            if (column == null) {
                continue;
            }
            if (columns.putIfAbsent(column, i) != null) {
                throw ApiException.badRequest("Duplicate column: " + column);
            }
        }
        List<String> missing = AMOUNT_COLUMNS.stream().filter(c -> !columns.containsKey(c)).toList();
        if (!missing.isEmpty()) {
            throw ApiException.badRequest("Missing required column(s): " + String.join(", ", missing));
        }
        if (!columns.containsKey(STUDENT_ID) && !columns.containsKey(EMAIL)) {
            throw ApiException.badRequest("CSV needs a studentId or email column");
        }
        return columns;
    }

    private static ParsedRow parseRow(CSVRecord record, Map<String, Integer> columns,
                                      Map<Long, List<String>> problems) {
        long rowNumber = record.getRecordNumber();
        List<String> issues = new ArrayList<>();
        String studentId = cell(record, columns, STUDENT_ID).toLowerCase(Locale.ROOT);
        String email = EmailNormalizer.normalize(cell(record, columns, EMAIL));

        if (!studentId.isEmpty()) {
            if (!ObjectIdGenerator.isValid(studentId)) {
                issues.add("Invalid studentId");
            }
            email = "";
        } else if (email.isEmpty()) {
            issues.add("Missing studentId or email");
        } else if (!email.matches("[^@\\s]+@[^@\\s]+")) {
            issues.add("Invalid email");
        }

        BigDecimal[] amounts = new BigDecimal[AMOUNT_COLUMNS.size()];
        for (int i = 0; i < amounts.length; i++) {
            String column = AMOUNT_COLUMNS.get(i);
            try {
                amounts[i] = DuesAmounts.parse(column, cell(record, columns, column));
            } catch (IllegalArgumentException ex) {
                issues.add(ex.getMessage());
            }
        }
        if (!issues.isEmpty()) {
            problems.put(rowNumber, issues);
        }
        return new ParsedRow(rowNumber, studentId, email, amounts[0], amounts[1], amounts[2]);
    }

    private static String cell(CSVRecord record, Map<String, Integer> columns, String column) {
        Integer index = columns.get(column);
        if (index == null || index >= record.size()) {
            return "";
        }
        return record.get(index).trim();
    }

    private static boolean isBlank(CSVRecord record) {
        for (String value : record) {
            if (!value.isBlank()) {
                return false;
            }
        }
        return true;
    }

    // --- students ---------------------------------------------------------------------

    /** Resolves ids and emails with two queries and fills in each row's student id. */
    private void resolveStudents(List<ParsedRow> rows, Map<Long, List<String>> problems) {
        List<String> ids = rows.stream().map(ParsedRow::studentId).filter(ObjectIdGenerator::isValid)
                .distinct().toList();
        List<String> emails = rows.stream().filter(r -> r.studentId().isEmpty() && !r.email().isEmpty())
                .map(ParsedRow::email).distinct().toList();

        Map<String, String> roleById = new HashMap<>();
        Map<String, String> idByEmail = new HashMap<>();
        if (!ids.isEmpty()) {
            // Ids are bound as text[]: CHAR(24) arrays do not match reliably on PostgreSQL.
            jdbc.query(con -> {
                var ps = con.prepareStatement("select id::text, role from users where id::text = any(?)");
                ps.setArray(1, textArray(con, ids));
                return ps;
            }, rs -> {
                roleById.put(rs.getString(1), rs.getString(2));
            });
        }
        if (!emails.isEmpty()) {
            jdbc.query(con -> {
                var ps = con.prepareStatement(
                        "select id::text, role, lower(email) from users where lower(email) = any(?)");
                ps.setArray(1, textArray(con, emails));
                return ps;
            }, rs -> {
                roleById.put(rs.getString(1), rs.getString(2));
                idByEmail.put(rs.getString(3), rs.getString(1));
            });
        }

        for (ParsedRow row : rows) {
            if (problems.containsKey(row.number())) {
                continue;
            }
            String id = row.studentId().isEmpty() ? idByEmail.get(row.email()) : row.studentId();
            String label = row.studentId().isEmpty() ? row.email() : row.studentId();
            String role = id == null ? null : roleById.get(id);
            if (role == null) {
                problems.put(row.number(), new ArrayList<>(List.of("Student not found: " + label)));
            } else if (!Role.STUDENT.value().equals(role)) {
                problems.put(row.number(), new ArrayList<>(List.of("Not a student account: " + label)));
            } else {
                row.resolve(id);
            }
        }
    }

    private static Array textArray(java.sql.Connection con, Collection<String> values) throws java.sql.SQLException {
        return con.createArrayOf("text", values.toArray());
    }

    private static void rejectDuplicates(List<ParsedRow> rows, Map<Long, List<String>> problems) {
        Map<String, Long> firstRow = new HashMap<>();
        for (ParsedRow row : rows) {
            if (problems.containsKey(row.number())) {
                continue;
            }
            Long first = firstRow.putIfAbsent(row.studentId(), row.number());
            if (first != null) {
                problems.put(row.number(), new ArrayList<>(List.of(
                        "Duplicate student (also in row " + first + ")")));
            }
        }
    }

    /** A data row; {@code studentId} is filled in from the email once resolved. */
    private static final class ParsedRow {
        private final long number;
        private String studentId;
        private final String email;
        private final BigDecimal library;
        private final BigDecimal lab;
        private final BigDecimal fees;

        ParsedRow(long number, String studentId, String email, BigDecimal library, BigDecimal lab,
                  BigDecimal fees) {
            this.number = number;
            this.studentId = studentId;
            this.email = email;
            this.library = library;
            this.lab = lab;
            this.fees = fees;
        }

        void resolve(String id) {
            this.studentId = id;
        }

        long number() { return number; }
        String studentId() { return studentId; }
        String email() { return email; }
        BigDecimal library() { return library; }
        BigDecimal lab() { return lab; }
        BigDecimal fees() { return fees; }
    }
}
