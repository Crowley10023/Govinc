package com.govinc.macro.model;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface UserLandingMacroRepository extends JpaRepository<UserLandingMacro, Long> {

    @Query("SELECT l FROM UserLandingMacro l WHERE l.user.id = :userId ORDER BY l.position ASC, l.id ASC")
    List<UserLandingMacro> findByUserOrdered(@Param("userId") Long userId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("DELETE FROM UserLandingMacro l WHERE l.user.id = :userId")
    int deleteByUserId(@Param("userId") Long userId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("DELETE FROM UserLandingMacro l WHERE l.macro.id = :macroId")
    int deleteByMacroId(@Param("macroId") Long macroId);
}
