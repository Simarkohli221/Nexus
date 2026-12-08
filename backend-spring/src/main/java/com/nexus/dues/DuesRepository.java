package com.nexus.dues;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DuesRepository extends JpaRepository<Dues, String> {

    Optional<Dues> findByStudentId(String studentId);
}
