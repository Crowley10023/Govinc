package com.govinc.assessment;

import java.util.Arrays;
import java.util.Optional;

/**
 * CR-008 point 3: level of a CIA protection need (confidentiality, integrity, availability). The rank is the value on the
 * radar chart (0 = not set); the criticality of an assessment is the highest of its three levels.
 */
public enum ProtectionLevel {
    LOW(1),
    MEDIUM(2),
    HIGH(3),
    CRITICAL(4);

    /** The highest rank on the chart scale. */
    public static final int MAX_RANK = 4;

    private final int rank;

    ProtectionLevel(int rank) {
        this.rank = rank;
    }

    public int rank() {
        return rank;
    }

    /** The rank of a possibly unset level: 0 for null. */
    public static int rankOf(ProtectionLevel level) {
        return level == null ? 0 : level.rank;
    }

    /** The highest of the given levels; empty when none is set. */
    public static Optional<ProtectionLevel> highest(ProtectionLevel... levels) {
        return Arrays.stream(levels).filter(l -> l != null).max((a, b) -> Integer.compare(a.rank, b.rank));
    }

    /** Parses the name (case-insensitive); empty for null, blank or unknown text. */
    public static Optional<ProtectionLevel> parse(String name) {
        if (name == null || name.isBlank()) {
            return Optional.empty();
        }
        return Arrays.stream(values()).filter(l -> l.name().equalsIgnoreCase(name.strip())).findFirst();
    }
}
