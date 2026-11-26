package com.govinc.catalog;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface SecurityControlRepository extends JpaRepository<SecurityControl, Long> {

    /** Slim row for the navigation search. */
    interface SearchRow {
        Long getId();
        String getName();
        String getReference();
        String getDomainName();
    }

    @Query("SELECT c.id AS id, c.name AS name, c.reference AS reference, d.name AS domainName "
            + "FROM SecurityControl c LEFT JOIN c.securityControlDomain d")
    List<SearchRow> findSearchRows();
}
