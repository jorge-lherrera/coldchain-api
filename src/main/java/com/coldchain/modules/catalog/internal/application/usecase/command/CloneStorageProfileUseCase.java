package com.coldchain.modules.catalog.internal.application.usecase.command;

import com.coldchain.modules.catalog.api.ProfileStatus;
import com.coldchain.modules.catalog.api.dto.StorageProfileResult;
import com.coldchain.modules.catalog.internal.application.mapper.CatalogApiMapper;
import com.coldchain.modules.catalog.internal.domain.model.StorageProfile;
import com.coldchain.modules.catalog.internal.domain.repository.StorageProfileRepository;
import com.coldchain.modules.catalog.internal.exception.CatalogErrorCode;
import com.coldchain.shared.annotation.UseCase;
import com.coldchain.shared.exception.DomainException;
import com.coldchain.shared.security.CurrentActor;
import java.util.UUID;
import org.springframework.transaction.annotation.Transactional;

@UseCase
public class CloneStorageProfileUseCase {

    private final StorageProfileRepository profiles;

    private final CatalogApiMapper mapper;

    private final CurrentActor currentActor;

    public CloneStorageProfileUseCase(StorageProfileRepository profiles, CatalogApiMapper mapper,
            CurrentActor currentActor) {
        this.profiles = profiles;
        this.mapper = mapper;
        this.currentActor = currentActor;
    }

    @Transactional
    public StorageProfileResult execute(UUID profileId) {
        StorageProfile current = profiles.findOwned(profileId, currentActor.requireOrganizationId())
                .orElseThrow(() -> DomainException.of(CatalogErrorCode.PROFILE_NOT_FOUND));
        if (current.status() == ProfileStatus.DRAFT) {
            throw DomainException.of(CatalogErrorCode.PROFILE_STILL_DRAFT);
        }
        if (current.status() == ProfileStatus.RETIRED) {
            throw DomainException.of(CatalogErrorCode.PROFILE_RETIRED);
        }
        boolean draftWaiting = profiles.findVersionsOf(current.organizationId(), current.code()).stream()
                .anyMatch(version -> version.version() > current.version());
        if (draftWaiting) {
            throw DomainException.of(CatalogErrorCode.PROFILE_NEXT_VERSION_PENDING);
        }
        return mapper.toResult(profiles.save(current.nextVersion()));
    }
}
