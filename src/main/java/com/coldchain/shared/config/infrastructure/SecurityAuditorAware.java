package com.coldchain.shared.config.infrastructure;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.AuditorAware;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

@Component
public class SecurityAuditorAware implements AuditorAware<UUID> {

    public static final UUID SYSTEM = UUID.fromString("00000000-0000-0000-0000-000000000000");

    @Override
    public Optional<UUID> getCurrentAuditor() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) {
            return Optional.of(SYSTEM);
        }
        return Optional.of(switch (authentication.getPrincipal()) {
            case UUID actor -> actor;
            case Jwt token -> subjectOf(token);
            default -> SYSTEM;
        });
    }

    private static UUID subjectOf(Jwt token) {
        if (token.getSubject() == null) {
            return SYSTEM;
        }
        try {
            return UUID.fromString(token.getSubject());
        } catch (IllegalArgumentException notAnActor) {
            return SYSTEM;
        }
    }
}
