package com.coldchain.shared.config.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

class SecurityAuditorAwareTest {

    private final SecurityAuditorAware auditorAware = new SecurityAuditorAware();

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void anUnauthenticatedWriteIsAttributedToTheSystemActorAndNeverToNobody() {
        assertThat(auditorAware.getCurrentAuditor()).contains(SecurityAuditorAware.SYSTEM);
    }

    @Test
    void anAuthenticatedWriteIsAttributedToTheUserBehindIt() {
        UUID actor = UUID.fromString("0192f0a1-2b3c-7d4e-8f01-23456789abcd");
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(actor, null, List.of()));

        assertThat(auditorAware.getCurrentAuditor()).contains(actor);
    }

    @Test
    void aTokenWriteIsAttributedToTheSubjectItWasIssuedTo() {
        UUID actor = UUID.fromString("0192f0a1-2b3c-7d4e-8f01-23456789abce");
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(
                Jwt.withTokenValue("token").header("alg", "HS256").subject(actor.toString())
                        .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build(),
                List.of()));

        assertThat(auditorAware.getCurrentAuditor())
                .describedAs("every request arrives with a JWT principal, never with a bare UUID")
                .contains(actor);
    }

    @Test
    void aTokenWhoseSubjectIsNotAnActorIsTheSystem() {
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(
                Jwt.withTokenValue("token").header("alg", "HS256").subject("coldchain-triage")
                        .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build(),
                List.of()));

        assertThat(auditorAware.getCurrentAuditor()).contains(SecurityAuditorAware.SYSTEM);
    }

    @Test
    void anAnonymousPrincipalDoesNotBecomeAFabricatedUser() {
        SecurityContextHolder.getContext().setAuthentication(new AnonymousAuthenticationToken(
                "key", "anonymousUser", List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS"))));

        assertThat(auditorAware.getCurrentAuditor()).contains(SecurityAuditorAware.SYSTEM);
    }
}
