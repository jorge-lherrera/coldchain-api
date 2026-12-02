package com.coldchain.modules.catalog.internal.domain.repository;

import com.coldchain.modules.catalog.internal.domain.model.StorageProfile;
import com.coldchain.shared.pagination.PageCriteria;
import com.coldchain.shared.pagination.PagedResult;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface StorageProfileRepository {

    StorageProfile save(StorageProfile profile);

    Optional<StorageProfile> findOwned(UUID id, UUID organizationId);

    List<StorageProfile> findVersionsOf(UUID organizationId, String code);

    PagedResult<StorageProfile> findByOrganization(UUID organizationId, PageCriteria criteria);
}
