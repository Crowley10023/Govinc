package com.govinc.translation;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ContentTranslationRepository extends JpaRepository<ContentTranslation, Long> {

    Optional<ContentTranslation> findByEntityTypeAndEntityIdAndFieldNameAndLanguage(String entityType, Long entityId, String fieldName, String language);

    List<ContentTranslation> findByEntityTypeAndEntityId(String entityType, Long entityId);

    List<ContentTranslation> findByEntityTypeAndLanguageAndEntityIdIn(String entityType, String language, Collection<Long> entityIds);

    List<ContentTranslation> findByEntityTypeAndEntityIdIn(String entityType, Collection<Long> entityIds);

    @Transactional
    @Modifying
    @Query("DELETE FROM ContentTranslation t WHERE t.entityType = :type AND t.language = :language AND t.entityId IN :ids")
    int deleteLanguage(@Param("type") String type, @Param("language") String language, @Param("ids") Collection<Long> ids);

    @Transactional
    @Modifying
    @Query("DELETE FROM ContentTranslation t WHERE t.entityType = :type AND t.createdAt < :before")
    int deleteOlderThan(@Param("type") String type, @Param("before") LocalDateTime before);

    @Transactional
    @Modifying
    @Query("DELETE FROM ContentTranslation t WHERE t.entityType = :type AND t.entityId = :id")
    int deleteEntity(@Param("type") String type, @Param("id") Long id);
}
