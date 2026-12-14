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

    /** CR-008 point 5: translation settings of a catalog, written without touching the rest of the entity. */
    @org.springframework.transaction.annotation.Transactional
    @org.springframework.data.jpa.repository.Modifying
    @Query("UPDATE SecurityCatalog c SET c.translationLanguages = :languages WHERE c.id = :id")
    int updateTranslationLanguages(@org.springframework.data.repository.query.Param("id") Long id,
                                   @org.springframework.data.repository.query.Param("languages") String languages);

    @org.springframework.transaction.annotation.Transactional
    @org.springframework.data.jpa.repository.Modifying
    @Query("UPDATE SecurityCatalog c SET c.sourceLanguage = :language WHERE c.id = :id")
    int updateSourceLanguage(@org.springframework.data.repository.query.Param("id") Long id,
                             @org.springframework.data.repository.query.Param("language") String language);

    @org.springframework.transaction.annotation.Transactional
    @org.springframework.data.jpa.repository.Modifying
    @Query("UPDATE SecurityCatalog c SET c.translationGlossary = :glossary WHERE c.id = :id")
    int updateTranslationGlossary(@org.springframework.data.repository.query.Param("id") Long id,
                                  @org.springframework.data.repository.query.Param("glossary") String glossary);

    /** CR-008 point 5: catalogs that use a maturity model (to find the catalog of a maturity answer). */
    List<SecurityCatalog> findByMaturityModelId(Long maturityModelId);
}
