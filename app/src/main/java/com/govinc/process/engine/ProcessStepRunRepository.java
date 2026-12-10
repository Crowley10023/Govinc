package com.govinc.process.engine;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ProcessStepRunRepository extends JpaRepository<ProcessStepRun, Long> {
    List<ProcessStepRun> findByRunIdOrderBySequenceAsc(Long runId);
}
