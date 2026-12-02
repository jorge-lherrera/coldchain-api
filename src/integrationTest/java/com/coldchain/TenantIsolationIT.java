package com.coldchain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.coldchain.modules.identity.api.IdentityApi;
import com.coldchain.modules.identity.api.OrganizationKind;
import com.coldchain.modules.identity.api.RoleCode;
import com.coldchain.modules.identity.api.dto.AssignRoleCommand;
import com.coldchain.modules.identity.api.dto.InviteUserCommand;
import com.coldchain.modules.identity.api.dto.RegisterOrganizationCommand;
import com.coldchain.modules.identity.api.dto.RegisterOrganizationResult;
import com.coldchain.modules.identity.api.dto.RevokeRoleCommand;
import com.coldchain.modules.identity.api.dto.UserResult;
import com.coldchain.shared.exception.DomainException;
import com.coldchain.shared.pagination.PageCriteria;
import com.coldchain.shared.pagination.PagedResult;
import com.coldchain.shared.pagination.SortDirection;
import com.coldchain.shared.pagination.SortOrder;
import com.coldchain.shared.util.RawUuid;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

@IntegrationTest
class TenantIsolationIT {

    private static final PageCriteria FIRST_PAGE =
            new PageCriteria(0, 50, List.of(new SortOrder("email", SortDirection.ASC)));

    @Autowired
    private IdentityApi identity;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void anOrganizationOnlySeesItsOwnPeople() {
        RegisterOrganizationResult mine = register("mine");
        RegisterOrganizationResult theirs = register("theirs");
        String myDriver = invite(mine);
        String theirDriver = invite(theirs);

        PagedResult<UserResult> seen = identity.listUsers(mine.organizationId(), FIRST_PAGE);

        assertThat(seen.content()).extracting(UserResult::email)
                .describedAs("a listing that leaks one row of another tenant has leaked the tenant")
                .contains(mine.email(), myDriver)
                .doesNotContain(theirs.email(), theirDriver);
        assertThat(seen.content()).extracting(UserResult::organizationId)
                .containsOnly(mine.organizationId());
    }

    @Test
    void theOtherOrganizationSeesTheMirrorImage() {
        RegisterOrganizationResult mine = register("mine");
        RegisterOrganizationResult theirs = register("theirs");
        invite(mine);
        String theirDriver = invite(theirs);

        PagedResult<UserResult> seen = identity.listUsers(theirs.organizationId(), FIRST_PAGE);

        assertThat(seen.content()).extracting(UserResult::email)
                .contains(theirs.email(), theirDriver)
                .doesNotContain(mine.email());
        assertThat(seen.totalElements())
                .describedAs("the count belongs to the tenant, not to the table")
                .isEqualTo(2);
    }

    @Test
    void anAdministratorCannotGrantOrRevokeRolesOnAnotherOrganizationsPeople() {
        RegisterOrganizationResult mine = register("mine");
        RegisterOrganizationResult theirs = register("theirs");

        assertThatThrownBy(() -> ActingAs.user(theirs.administratorId(), theirs.organizationId(),
                () -> identity.assignRole(new AssignRoleCommand(mine.administratorId(), RoleCode.DISPATCHER))))
                .describedAs("a user id from another tenant is a user that does not exist")
                .isInstanceOf(DomainException.class)
                .extracting(failure -> ((DomainException) failure).errorCode().name())
                .isEqualTo("USER_NOT_FOUND");
        assertThatThrownBy(() -> ActingAs.user(theirs.administratorId(), theirs.organizationId(), () -> {
            identity.revokeRole(new RevokeRoleCommand(mine.administratorId(), RoleCode.ORG_ADMIN));
            return null;
        }))
                .isInstanceOf(DomainException.class)
                .extracting(failure -> ((DomainException) failure).errorCode().name())
                .isEqualTo("USER_NOT_FOUND");
    }

    @Test
    void theLastAdministratorStaysEvenWhenAnInvitedOneIsDemoted() {
        RegisterOrganizationResult mine = register("mine");
        UUID pending = ActingAs.user(mine.administratorId(), mine.organizationId(),
                () -> identity.inviteUser(new InviteUserCommand(mine.organizationId(),
                        "deputy-" + UUID.randomUUID().toString().substring(0, 8) + "@tenant.test",
                        "Deputy", RoleCode.ORG_ADMIN))).userId();

        ActingAs.user(mine.administratorId(), mine.organizationId(), () -> {
            identity.revokeRole(new RevokeRoleCommand(pending, RoleCode.ORG_ADMIN));
            return null;
        });

        assertThatThrownBy(() -> ActingAs.user(mine.administratorId(), mine.organizationId(), () -> {
            identity.revokeRole(new RevokeRoleCommand(mine.administratorId(), RoleCode.ORG_ADMIN));
            return null;
        }))
                .describedAs("an invitation nobody accepted never counted as an administrator, so taking "
                        + "its role away is allowed, and taking the only active one's is not")
                .isInstanceOf(DomainException.class)
                .extracting(failure -> ((DomainException) failure).errorCode().name())
                .isEqualTo("LAST_ADMINISTRATOR");
    }

    @Test
    void aLapsedInvitationDoesNotHoldTheAddressForever() {
        RegisterOrganizationResult mine = register("mine");
        String email = "late-" + UUID.randomUUID().toString().substring(0, 8) + "@tenant.test";
        UUID first = ActingAs.user(mine.administratorId(), mine.organizationId(),
                () -> identity.inviteUser(new InviteUserCommand(mine.organizationId(), email, "Late Driver",
                        RoleCode.DRIVER))).userId();
        jdbc.update("UPDATE app_user SET activation_expires_at = SYSTIMESTAMP - INTERVAL '1' DAY WHERE id = ?",
                RawUuid.toBytes(first));

        UUID second = ActingAs.user(mine.administratorId(), mine.organizationId(),
                () -> identity.inviteUser(new InviteUserCommand(mine.organizationId(), email, "Late Driver",
                        RoleCode.VIEWER))).userId();

        assertThat(second)
                .describedAs("inviting again renews the same person rather than refusing the address")
                .isEqualTo(first);
        assertThatThrownBy(() -> ActingAs.user(mine.administratorId(), mine.organizationId(),
                () -> identity.inviteUser(new InviteUserCommand(mine.organizationId(), email, "Late Driver",
                        RoleCode.VIEWER))))
                .describedAs("an invitation still running is not overwritten")
                .isInstanceOf(DomainException.class)
                .extracting(failure -> ((DomainException) failure).errorCode().name())
                .isEqualTo("EMAIL_ALREADY_REGISTERED");
    }

    private RegisterOrganizationResult register(String who) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        return identity.registerOrganization(new RegisterOrganizationCommand(
                "TAX-" + suffix, who + " Logistics S.A.", who, OrganizationKind.CARRIER, "UY",
                who + "-admin-" + suffix + "@tenant.test", who + " Admin", "Tenant!Secret42"));
    }

    private String invite(RegisterOrganizationResult organization) {
        String email = "driver-" + UUID.randomUUID().toString().substring(0, 8) + "@tenant.test";
        return ActingAs.user(organization.administratorId(), organization.organizationId(),
                () -> identity.inviteUser(new InviteUserCommand(organization.organizationId(), email,
                        "Invited Driver", RoleCode.DRIVER))).email();
    }
}
