package com.govinc.process.engine;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

public interface ProcessRunRepository extends JpaRepository<ProcessRun, Long>,
        org.springframework.data.jpa.repository.JpaSpecificationExecutor<ProcessRun> {
    long countByDefinitionId(Long definitionId);

    /**
     * Atomic status transition: succeeds for exactly one caller. Used to claim a waiting run for approval, rejection or
     * cancellation so a double click or two approvers can never run (or end) the same run twice.
     */
    @Modifying
    @org.springframework.transaction.annotation.Transactional
    @Query("UPDATE ProcessRun r SET r.status = :to WHERE r.id = :id AND r.status = :from")
    int claim(@org.springframework.data.repository.query.Param("id") Long id,
              @org.springframework.data.repository.query.Param("from") RunStatus from,
              @org.springframework.data.repository.query.Param("to") RunStatus to);

    java.util.Optional<ProcessRun> findFirstByDefinitionIdOrderByStartedAtDesc(Long definitionId);

    boolean existsByVersionIdAndEventId(Long versionId, String eventId);

    List<ProcessRun> findByStatusIn(Collection<RunStatus> statuses);

    List<ProcessRun> findByTriggerEntityTypeAndTriggerEntityIdOrderByStartedAtDesc(String entityType, Long entityId);

    java.util.Optional<ProcessRun> findByVersionIdAndEventId(Long versionId, String eventId);

    long countByDefinitionIdAndTriggerEntityTypeAndTriggerEntityIdAndStartedAtAfter(
            Long definitionId, String entityType, Long entityId, LocalDateTime since);

    @Modifying
    @Query("DELETE FROM ProcessStepRun s WHERE s.run.id IN (SELECT r.id FROM ProcessRun r WHERE r.startedAt < :cutoff)")
    int deleteStepsOlderThan(LocalDateTime cutoff);

    @Modifying
    @Query("DELETE FROM ProcessRun r WHERE r.startedAt < :cutoff")
    int deleteRunsOlderThan(LocalDateTime cutoff);
}
