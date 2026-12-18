package com.govinc.user;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.Optional;
import java.util.List;

public interface UserRepository extends JpaRepository<User, Long> {
    boolean existsByEmailIgnoreCase(String email);

    @Query("SELECT DISTINCT u FROM User u LEFT JOIN FETCH u.leadsOrgUnits WHERE u.email = :email")
    Optional<User> findByEmail(@Param("email") String email);

    @Query("SELECT DISTINCT u FROM User u LEFT JOIN FETCH u.leadsOrgUnits WHERE LOWER(u.email) = LOWER(:email)")
    Optional<User> findByEmailIgnoreCase(@Param("email") String email);
    
    @Query("SELECT DISTINCT u FROM User u LEFT JOIN FETCH u.leadsOrgUnits")
    List<User> findAll();

    /** Slim row for the navigation search. */
    interface SearchRow {
        Long getId();
        String getFirstName();
        String getLastName();
        String getEmail();
        Role getRole();
    }

    @Query("SELECT u.id AS id, u.firstName AS firstName, u.lastName AS lastName, u.email AS email, u.role AS role FROM User u")
    List<SearchRow> findSearchRows();

    List<User> findByRoleOrderByIdAsc(Role role);
}