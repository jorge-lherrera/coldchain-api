package com.coldchain.modules.catalog.internal.application.usecase.command;

import com.coldchain.modules.catalog.api.ProfileStatus;
import com.coldchain.modules.catalog.api.dto.StorageProfileResult;
import com.coldchain.modules.catalog.internal.application.mapper.CatalogApiMapper;
import com.coldchain.modules.catalog.internal.domain.model.Product;
import com.coldchain.modules.catalog.internal.domain.model.StorageProfile;
import com.coldchain.modules.catalog.internal.domain.repository.ProductRepository;
import com.coldchain.modules.catalog.internal.domain.repository.StorageProfileRepository;
import com.coldchain.modules.catalog.internal.exception.CatalogErrorCode;
import com.coldchain.shared.annotation.UseCase;
import com.coldchain.shared.exception.DomainException;
import com.coldchain.shared.security.CurrentActor;
import java.util.UUID;
import org.springframework.transaction.annotation.Transactional;

@UseCase
public class ActivateStorageProfileUseCase {

    private final StorageProfileRepository profiles;

    private final ProductRepository products;

    private final CatalogApiMapper mapper;

    private final CurrentActor currentActor;

    public ActivateStorageProfileUseCase(StorageProfileRepository profiles, ProductRepository products,
            CatalogApiMapper mapper, CurrentActor currentActor) {
        this.profiles = profiles;
        this.products = products;
        this.mapper = mapper;
        this.currentActor = currentActor;
    }

    @Transactional
    public StorageProfileResult execute(UUID profileId) {
        StorageProfile profile = profiles.findOwned(profileId, currentActor.requireOrganizationId())
                .orElseThrow(() -> DomainException.of(CatalogErrorCode.PROFILE_NOT_FOUND));
        if (profile.status() == ProfileStatus.ACTIVE) {
            throw DomainException.of(CatalogErrorCode.PROFILE_ALREADY_ACTIVE);
        }
        if (profile.status() == ProfileStatus.RETIRED) {
            throw DomainException.of(CatalogErrorCode.PROFILE_RETIRED);
        }
        StorageProfile activated = profiles.save(profile.activate());
        profiles.findVersionsOf(profile.organizationId(), profile.code()).stream()
                .filter(StorageProfile::usable)
                .filter(previous -> !previous.id().equals(activated.id()))
                .forEach(previous -> supersede(previous, activated));
        return mapper.toResult(activated);
    }

    private void supersede(StorageProfile previous, StorageProfile activated) {
        profiles.save(previous.retire());
        for (Product product : products.findUsing(previous.id())) {
            products.save(product.describedAs(product.name(), activated.id()));
        }
    }
}
