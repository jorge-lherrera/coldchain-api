package com.coldchain.modules.identity.internal.application.usecase.command;

import com.coldchain.modules.identity.api.RoleCode;
import com.coldchain.modules.identity.api.dto.RevokeRoleCommand;
import com.coldchain.modules.identity.api.event.RoleRevoked;
import com.coldchain.modules.identity.internal.application.CurrentIdentityActor;
import com.coldchain.modules.identity.internal.domain.model.AppUser;
import com.coldchain.modules.identity.internal.domain.model.Role;
import com.coldchain.modules.identity.internal.domain.repository.AppUserRepository;
import com.coldchain.modules.identity.internal.domain.repository.OrganizationRepository;
import com.coldchain.modules.identity.internal.domain.repository.RoleRepository;
import com.coldchain.modules.identity.internal.exception.IdentityErrorCode;
import com.coldchain.shared.annotation.UseCase;
import com.coldchain.shared.exception.DomainException;
import com.coldchain.shared.security.CurrentActor;
import java.time.Clock;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.annotation.Transactional;

@UseCase
public class RevokeRoleUseCase {

    private final AppUserRepository users;

    private final RoleRepository roles;

    private final OrganizationRepository organizations;

    private final CurrentActor currentActor;

    private final CurrentIdentityActor identityActor;

    private final ApplicationEventPublisher events;

    private final Clock clock;

    public RevokeRoleUseCase(AppUserRepository users, RoleRepository roles,
            OrganizationRepository organizations, CurrentActor currentActor,
            CurrentIdentityActor identityActor, ApplicationEventPublisher events, Clock clock) {
        this.users = users;
        this.roles = roles;
        this.organizations = organizations;
        this.currentActor = currentActor;
        this.identityActor = identityActor;
        this.events = events;
        this.clock = clock;
    }

    @Transactional
    public void execute(RevokeRoleCommand command) {
        AppUser user = users.findMember(command.userId(), currentActor.requireOrganizationId())
                .orElseThrow(() -> DomainException.of(IdentityErrorCode.USER_NOT_FOUND));
        Role role = roles.findByCode(command.role())
                .orElseThrow(() -> DomainException.of(IdentityErrorCode.ROLE_NOT_FOUND));
        if (!roles.granted(user.id(), role.id())) {
            throw DomainException.of(IdentityErrorCode.ROLE_NOT_GRANTED);
        }
        if (command.role() == RoleCode.ORG_ADMIN && user.active()) {
            organizations.lock(user.organizationId());
            if (users.countAdministrators(user.organizationId()) <= 1) {
                throw DomainException.of(IdentityErrorCode.LAST_ADMINISTRATOR);
            }
        }
        if (!roles.revoke(user.id(), role.id())) {
            throw DomainException.of(IdentityErrorCode.ROLE_NOT_GRANTED);
        }
        events.publishEvent(new RoleRevoked(user.organizationId(), identityActor.type(),
                identityActor.id(), user.id(), command.role(), clock.instant()));
    }
}
