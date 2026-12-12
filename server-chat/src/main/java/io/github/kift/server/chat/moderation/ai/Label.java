package io.github.kift.server.chat.moderation.ai;

import io.github.kift.domain.chat.entity.SanctionReason;

import java.util.Optional;

public enum Label {
    NONE, ABUSE, ADVERTISEMENT, PRIVACY;

    public Optional<SanctionReason> toReason() {
        return switch (this) {
            case NONE -> Optional.empty();
            case ABUSE -> Optional.of(SanctionReason.ABUSE);
            case ADVERTISEMENT -> Optional.of(SanctionReason.ADVERTISEMENT);
            case PRIVACY -> Optional.of(SanctionReason.PRIVACY);
        };
    }
}
