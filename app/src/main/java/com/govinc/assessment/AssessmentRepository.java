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

    /** One row of a "per catalog and month" count (catalogId is null for assessments without a catalog). */
    interface CatalogMonthCount {
        Long getCatalogId();
        Integer getYr();
        Integer getMo();
        long getCnt();
    }

    /** Assessments created in [from, to), grouped in the database by catalog, year and month (CR-007 point 4). */
    @Query("SELECT a.securityCatalog.id AS catalogId, YEAR(a.creationDate) AS yr, MONTH(a.creationDate) AS mo, COUNT(a) AS cnt "
            + "FROM Assessment a WHERE a.creationDate >= :from AND a.creationDate < :to "
            + "GROUP BY a.securityCatalog.id, YEAR(a.creationDate), MONTH(a.creationDate)")
    List<CatalogMonthCount> countCreatedPerCatalogAndMonth(@Param("from") java.time.LocalDate from, @Param("to") java.time.LocalDate to);

    /**
     * CLOSED assessments whose close date lies in [from, to), grouped in the database by catalog, year and month
     * (CR-007 decision D6). Reopening clears the close date and the status, so reopened assessments are not counted.
     */
    @Query("SELECT a.securityCatalog.id AS catalogId, YEAR(a.closeDate) AS yr, MONTH(a.closeDate) AS mo, COUNT(a) AS cnt "
            + "FROM Assessment a WHERE a.status = com.govinc.assessment.AssessmentStatus.CLOSED "
            + "AND a.closeDate >= :from AND a.closeDate < :to "
            + "GROUP BY a.securityCatalog.id, YEAR(a.closeDate), MONTH(a.closeDate)")
    List<CatalogMonthCount> countFinishedPerCatalogAndMonth(@Param("from") java.time.LocalDate from, @Param("to") java.time.LocalDate to);

    @Query("SELECT DISTINCT a FROM Assessment a JOIN a.orgServices s WHERE s.id = :orgServiceId AND a.status = com.govinc.assessment.AssessmentStatus.OPEN")
    List<Assessment> findOpenByOrgServiceId(@Param("orgServiceId") Long orgServiceId);
}
