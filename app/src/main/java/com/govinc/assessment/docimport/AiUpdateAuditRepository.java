package com.govinc.assessment.docimport;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AiUpdateAuditRepository extends JpaRepository<AiUpdateAudit, Long> {

    Optional<AiUpdateAudit> findByJobId(String jobId);

    List<AiUpdateAudit> findByAssessmentIdOrderByStartedAtDesc(Long assessmentId);
}
