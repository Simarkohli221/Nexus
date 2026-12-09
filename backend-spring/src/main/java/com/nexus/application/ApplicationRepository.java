package com.nexus.application;

import com.nexus.application.entity.Application;
import com.nexus.application.entity.ApplicationStage;
import com.nexus.application.entity.ApplicationStatus;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ApplicationRepository extends JpaRepository<Application, String> {

    /** A student's applications, newest first, with the student loaded. */
    @Query("""
            select a from Application a join fetch a.student s
            where s.id = :studentId
            order by a.createdAt desc, a.id desc""")
    List<Application> findAllForStudent(@Param("studentId") String studentId);

    /** A staff review queue, oldest first (first come, first served), with students loaded. */
    @Query("""
            select a from Application a join fetch a.student
            where a.currentStage = :stage and a.status = :status
            order by a.createdAt asc, a.id asc""")
    List<Application> findQueue(@Param("stage") ApplicationStage stage, @Param("status") ApplicationStatus status);

    boolean existsByStudent_IdAndStatusIn(String studentId, Collection<ApplicationStatus> statuses);

    /**
     * Loads and row-locks one application (SELECT ... FOR UPDATE) until the transaction ends,
     * so concurrent approve/reject requests on it run one after the other.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Application a where a.id = :id")
    Optional<Application> findByIdForUpdate(@Param("id") String id);
}
