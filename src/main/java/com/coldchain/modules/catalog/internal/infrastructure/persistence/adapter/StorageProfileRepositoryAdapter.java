package com.coldchain.modules.catalog.internal.infrastructure.persistence.adapter;

import com.coldchain.modules.catalog.internal.domain.model.StorageProfile;
import com.coldchain.modules.catalog.internal.domain.repository.StorageProfileRepository;
import com.coldchain.modules.catalog.internal.infrastructure.persistence.jpa.StorageProfileJpaRepository;
import com.coldchain.modules.catalog.internal.infrastructure.persistence.mapper.StorageProfilePersistenceMapper;
import com.coldchain.shared.pagination.PageCriteria;
import com.coldchain.shared.pagination.PagedResult;
import com.coldchain.shared.pagination.SpringDataPaging;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Repository;

@Repository
public class StorageProfileRepositoryAdapter implements StorageProfileRepository {

    private final StorageProfileJpaRepository profiles;

    private final StorageProfilePersistenceMapper mapper;

    public StorageProfileRepositoryAdapter(StorageProfileJpaRepository profiles,
            StorageProfilePersistenceMapper mapper) {
        this.profiles = profiles;
        this.mapper = mapper;
    }

    @Override
    public StorageProfile save(StorageProfile profile) {
        try {
            profiles.saveAndFlush(mapper.toEntity(profile));
        } catch (DataIntegrityViolationException cause) {
            throw CatalogConstraintTranslation.translate(cause);
        }
        return profile;
    }

    @Override
    public Optional<StorageProfile> findOwned(UUID id, UUID organizationId) {
        return profiles.findByIdAndOrganizationIdAndDeletedAtIsNull(id, organizationId)
                .map(mapper::toDomain);
    }

    @Override
    public List<StorageProfile> findVersionsOf(UUID organizationId, String code) {
        return profiles.findByOrganizationIdAndCodeIgnoreCaseAndDeletedAtIsNull(organizationId, code)
                .stream()
                .map(mapper::toDomain)
                .toList();
    }

    @Override
    public PagedResult<StorageProfile> findByOrganization(UUID organizationId, PageCriteria criteria) {
        return SpringDataPaging.toPagedResult(
                profiles.findByOrganizationIdAndDeletedAtIsNull(organizationId,
                        SpringDataPaging.toPageable(criteria)).map(mapper::toDomain),
                criteria);
    }
}
