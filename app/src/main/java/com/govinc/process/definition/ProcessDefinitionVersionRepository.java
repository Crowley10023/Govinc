package com.govinc.process.definition;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ProcessDefinitionVersionRepository extends JpaRepository<ProcessDefinitionVersion, Long> {
    List<ProcessDefinitionVersion> findByDefinitionIdOrderByVersionNumberDesc(Long definitionId);

    Optional<ProcessDefinitionVersion> findFirstByDefinitionIdAndStateOrderByVersionNumberDesc(Long definitionId, ProcessState state);

    List<ProcessDefinitionVersion> findByState(ProcessState state);
}
