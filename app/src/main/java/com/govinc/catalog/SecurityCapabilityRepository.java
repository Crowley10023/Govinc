package com.govinc.catalog;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SecurityCapabilityRepository extends JpaRepository<SecurityCapability, Long> {

    /** CR-008 point 5: the capabilities of one catalog (their texts are part of the translatable catalog content). */
    java.util.List<SecurityCapability> findBySecurityCatalogId(Long securityCatalogId);
}
