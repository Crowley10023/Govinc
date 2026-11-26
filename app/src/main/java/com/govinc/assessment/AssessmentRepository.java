package com.govinc.assessment;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface AssessmentRepository extends JpaRepository<Assessment, Long> {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM Assessment a WHERE a.id = :id")
    java.util.Optional<Assessment> findByIdForUpdate(@Param("id") Long id);

    @Query("SELECT COUNT(a) FROM Assessment a WHERE a.securityCatalog.id = :catalogId")
    long countBySecurityCatalogId(@Param("catalogId") Long catalogId);

    boolean existsByOrgUnitId(Long orgUnitId);

    long countByOrgUnitId(Long orgUnitId);

    List<Assessment> findByUsersId(Long userId);

    List<Assessment> findByCreatedById(Long userId);

    List<Assessment> findBySecurityCatalogId(Long catalogId);

    /** Slim row for the navigation search (no entity graph is loaded). */
    interface SearchRow {
        Long getId();
        String getName();
        String getOrgUnitName();
        String getCatalogName();
        AssessmentStatus getStatus();
    }

    @Query("SELECT a.id AS id, a.name AS name, o.name AS orgUnitName, c.name AS catalogName, a.status AS status "
            + "FROM Assessment a LEFT JOIN a.orgUnit o LEFT JOIN a.securityCatalog c")
    List<SearchRow> findSearchRows();

    List<Assessment> findBySecurityCatalogIdAndOrgUnitId(Long catalogId, Long orgUnitId);

    @Query("SELECT DISTINCT a FROM Assessment a JOIN a.orgServices s WHERE s.id = :orgServiceId AND a.status = com.govinc.assessment.AssessmentStatus.OPEN")
    List<Assessment> findOpenByOrgServiceId(@Param("orgServiceId") Long orgServiceId);
}
