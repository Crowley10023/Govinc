package com.govinc.governance;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import java.util.List;

public interface GovernanceProjectRepository extends JpaRepository<GovernanceProject, Long> {
    List<GovernanceProject> findByOwnerId(Long ownerId);
    List<GovernanceProject> findByProjectType(ProjectType projectType);

    /** Slim row for the navigation search. */
    interface SearchRow {
        Long getId();
        String getName();
        ProjectType getProjectType();
    }

    @Query("SELECT p.id AS id, p.name AS name, p.projectType AS projectType FROM GovernanceProject p")
    List<SearchRow> findSearchRows();
}
