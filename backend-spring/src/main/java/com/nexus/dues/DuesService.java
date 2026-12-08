package com.nexus.dues;

import com.nexus.common.exception.ApiException;
import com.nexus.common.id.ObjectIdGenerator;
import com.nexus.common.web.AuthenticatedUser;
import com.nexus.user.Role;
import com.nexus.user.User;
import com.nexus.user.UserRepository;
import java.math.BigDecimal;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reading and editing student dues. Every change runs under a row lock on the student's
 * dues ({@link #lockOrCreate}), shared with the CSV import and payment verification.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DuesService {

    private final DuesRepository dues;
    private final UserRepository users;

    /** Students see only their own dues; staff see anyone's. */
    @Transactional(readOnly = true)
    public DuesResponse get(AuthenticatedUser caller, String rawStudentId) {
        String studentId = parseStudentId(rawStudentId);
        if (caller.role() == Role.STUDENT && !caller.id().equals(studentId)) {
            throw ApiException.forbidden("Not authorized to view these dues");
        }
        return dues.findByStudentId(studentId)
                .map(DuesResponse::from)
                .orElseThrow(() -> ApiException.notFound("No dues record found"));
    }

    /** Lab staff set a student's dues; omitted amounts are kept. */
    @Transactional
    public DuesResponse set(AuthenticatedUser caller, SetDuesRequest request) {
        if (caller.role() != Role.LAB) {
            throw ApiException.forbidden("Only lab can update dues");
        }
        if (request == null) {
            throw ApiException.badRequest("Request body is required");
        }
        String studentId = parseStudentId(request.studentId());
        BigDecimal library = optionalAmount("libraryDue", request.libraryDue());
        BigDecimal lab = optionalAmount("labDue", request.labDue());
        BigDecimal fees = optionalAmount("feesDue", request.feesDue());
        requireStudent(studentId);

        Dues record = lockOrCreate(studentId).dues();
        record.setAmounts(library != null ? library : record.getLibraryDue(),
                lab != null ? lab : record.getLabDue(),
                fees != null ? fees : record.getFeesDue());
        dues.flush();
        log.info("Dues of student {} set by {} (status {})", studentId, caller.id(), record.getStatus().value());
        return DuesResponse.from(record);
    }

    /**
     * Returns the student's dues row locked FOR UPDATE, creating an all-zero row first when
     * there is none. Must run inside the caller's transaction.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public LockedDues lockOrCreate(String studentId) {
        boolean created = dues.insertIfAbsent(ObjectIdGenerator.generate(), studentId) == 1;
        Dues record = dues.findByStudentIdForUpdate(studentId)
                .orElseThrow(() -> new IllegalStateException("Dues row missing after insert"));
        return new LockedDues(record, created);
    }

    private void requireStudent(String studentId) {
        User user = users.findById(studentId).orElseThrow(() -> ApiException.notFound("Student not found"));
        if (user.getRole() != Role.STUDENT) {
            throw ApiException.badRequest("Dues can only be set for student accounts");
        }
    }

    private static BigDecimal optionalAmount(String field, BigDecimal value) {
        if (value == null) {
            return null;
        }
        DuesAmounts.problem(field, value).ifPresent(message -> {
            throw ApiException.badRequest(message);
        });
        return DuesAmounts.normalize(value);
    }

    static String parseStudentId(String raw) {
        String id = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (id.isEmpty()) {
            throw ApiException.badRequest("studentId is required");
        }
        if (!ObjectIdGenerator.isValid(id)) {
            throw ApiException.badRequest("Invalid student id");
        }
        return id;
    }
}
