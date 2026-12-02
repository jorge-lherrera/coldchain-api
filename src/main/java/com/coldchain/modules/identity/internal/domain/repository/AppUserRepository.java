package com.coldchain.modules.identity.internal.domain.repository;

import com.coldchain.modules.identity.internal.domain.model.AppUser;
import com.coldchain.shared.pagination.PageCriteria;
import com.coldchain.shared.pagination.PagedResult;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface AppUserRepository {

    AppUser save(AppUser user);

    Optional<AppUser> findById(UUID id);

    Optional<AppUser> findMember(UUID id, UUID organizationId);

    void recordLogin(UUID id, Instant when);

    Optional<AppUser> findByEmail(String email);

    Optional<AppUser> findByActivationTokenHash(String activationTokenHash);

    PagedResult<AppUser> findByOrganization(UUID organizationId, PageCriteria criteria);

    long countAdministrators(UUID organizationId);
}
