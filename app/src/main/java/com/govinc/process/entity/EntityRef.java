package com.govinc.process.entity;

import com.govinc.user.Role;

import java.util.Optional;

/**
 * Uniform reference to an entity: {@code TYPE:id} (for example {@code SECURITY_CATALOG:12}) or, for roles,
 * {@code ROLE:INFORMATION_SECURITY_MANAGER}.
 */
public record EntityRef(EntityType type, String key) {

    public static Optional<EntityRef> parse(String text) {
        if (text == null) {
            return Optional.empty();
        }
        int colon = text.indexOf(':');
        if (colon <= 0 || colon == text.length() - 1) {
            return Optional.empty();
        }
        EntityType type;
        try {
            type = EntityType.valueOf(text.substring(0, colon));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        String key = text.substring(colon + 1);
        if (type == EntityType.ROLE) {
            try {
                Role.valueOf(key);
            } catch (IllegalArgumentException e) {
                return Optional.empty();
            }
        } else {
            try {
                if (Long.parseLong(key) <= 0) {
                    return Optional.empty();
                }
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
        }
        return Optional.of(new EntityRef(type, key));
    }

    public static EntityRef of(EntityType type, Long id) {
        return new EntityRef(type, String.valueOf(id));
    }

    /** The numeric id; null for roles. */
    public Long id() {
        return type == EntityType.ROLE ? null : Long.valueOf(key);
    }

    @Override
    public String toString() {
        return type + ":" + key;
    }
}
