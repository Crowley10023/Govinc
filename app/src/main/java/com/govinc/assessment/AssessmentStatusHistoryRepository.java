package com.govinc.assessment;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AssessmentStatusHistoryRepository extends JpaRepository<AssessmentStatusHistory, Long> {

    /** Newest first. */
    List<AssessmentStatusHistory> findByAssessmentIdOrderByChangedAtDescIdDesc(Long assessmentId);

    Optional<AssessmentStatusHistory> findFirstByAssessmentIdOrderByIdDesc(Long assessmentId);
}
