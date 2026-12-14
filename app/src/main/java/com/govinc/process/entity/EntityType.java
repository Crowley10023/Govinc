package com.govinc.process.entity;

/** The kinds of entities a process can refer to. */
public enum EntityType {
    SECURITY_CATALOG,
    SECURITY_CONTROL,
    SECURITY_CONTROL_DOMAIN,
    SECURITY_CAPABILITY,
    MATURITY_MODEL,
    ASSESSMENT_STEREOTYPE,
    ORG_UNIT,
    ORG_SERVICE,
    ORG_SERVICE_ASSESSMENT,
    ASSESSMENT,
    GOVERNANCE_PROJECT,
    GOVERNANCE_TASK,
    COMPLIANCE_CHECK,
    USER,
    /** Not a stored entity: all users that have the role named by the key, e.g. {@code ROLE:INFORMATION_SECURITY_MANAGER}. */
    ROLE
}
