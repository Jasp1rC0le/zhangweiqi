package com.campusai.knowledge;

import java.time.LocalDateTime;
import java.time.ZoneId;

/** Business validity and editorial review are independent; neither is inferred from publication age. */
public final class KnowledgeFreshness {
    public static final String SOURCE_WITHDRAWN = "SOURCE_WITHDRAWN";
    private KnowledgeFreshness() {}

    public enum BusinessStatus { ACTIVE, NOT_YET_EFFECTIVE, EXPIRED, EXPIRY_UNVERIFIED }
    public enum ReviewStatus { UNREVIEWED, CURRENT, DUE }

    public static LocalDateTime now() {
        return LocalDateTime.now(ZoneId.of("Asia/Shanghai"));
    }

    public static BusinessStatus businessStatus(LocalDateTime effectiveAt, LocalDateTime expiresAt,
                                                 LocalDateTime reviewedAt, LocalDateTime now) {
        if (effectiveAt != null && effectiveAt.isAfter(now)) return BusinessStatus.NOT_YET_EFFECTIVE;
        if (expiresAt != null && !expiresAt.isAfter(now)) {
            // Legacy expiresAt sometimes held an internal review deadline. Keep it excluded from
            // retrieval until corrected, but never present that ambiguity as an official repeal.
            return reviewedAt == null || reviewedAt.isAfter(now)
                    ? BusinessStatus.EXPIRY_UNVERIFIED : BusinessStatus.EXPIRED;
        }
        return BusinessStatus.ACTIVE;
    }

    public static ReviewStatus reviewStatus(LocalDateTime reviewedAt, LocalDateTime reviewAfter,
                                             LocalDateTime now) {
        if (reviewedAt == null || reviewedAt.isAfter(now)) return ReviewStatus.UNREVIEWED;
        return reviewAfter != null && !reviewAfter.isAfter(now) ? ReviewStatus.DUE : ReviewStatus.CURRENT;
    }
}
