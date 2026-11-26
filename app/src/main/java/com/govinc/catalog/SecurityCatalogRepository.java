package com.govinc.catalog;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface SecurityCatalogRepository extends JpaRepository<SecurityCatalog, Long> {

    /** Slim row for the navigation search. */
    interface SearchRow {
        Long getId();
        String getName();
        String getRevision();
    }

    @Query("SELECT c.id AS id, c.name AS name, c.revision AS revision FROM SecurityCatalog c")
    List<SearchRow> findSearchRows();
}
