package com.nexus.dues;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DuesRepository extends JpaRepository<Dues, String> {

    Optional<Dues> findByStudentId(String studentId);

    /**
     * Loads and row-locks a student's dues (SELECT ... FOR UPDATE) until the transaction ends,
     * so manual edits, CSV imports and payments on the same student run one after the other.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from Dues d where d.studentId = :studentId")
    Optional<Dues> findByStudentIdForUpdate(@Param("studentId") String studentId);

    /**
     * Creates an all-zero dues row unless the student already has one. Safe under concurrency:
     * the unique key on student_id decides, instead of a check-then-insert race.
     *
     * @return 1 when a row was created, 0 when one already existed
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            insert into dues (id, student_id, library_due, lab_due, fees_due, status)
            values (:id, :studentId, 0, 0, 0, 'cleared')
            on conflict (student_id) do nothing""", nativeQuery = true)
    int insertIfAbsent(@Param("id") String id, @Param("studentId") String studentId);
}
