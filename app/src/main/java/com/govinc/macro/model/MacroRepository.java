package com.govinc.macro.model;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface MacroRepository extends JpaRepository<Macro, Long> {

    Optional<Macro> findByNameIgnoreCase(String name);

    @Query("SELECT m FROM Macro m ORDER BY LOWER(m.name)")
    List<Macro> findAllByName();

    @Modifying
    @Query("UPDATE Macro m SET m.createdBy = NULL WHERE m.createdBy.id = :userId")
    int clearCreatedBy(@Param("userId") Long userId);

    @Modifying
    @Query("UPDATE Macro m SET m.modifiedBy = NULL WHERE m.modifiedBy.id = :userId")
    int clearModifiedBy(@Param("userId") Long userId);
}
