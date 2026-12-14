package com.govinc.process.definition;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ProcessDefinitionRepository extends JpaRepository<ProcessDefinition, Long> {
    Optional<ProcessDefinition> findByTypeAndNameIgnoreCase(ProcessType type, String name);

    List<ProcessDefinition> findByState(ProcessState state);
}
