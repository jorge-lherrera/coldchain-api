package com.coldchain.modules.catalog.internal.application.usecase.query;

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

@UseCase
public class GetProductProfileUseCase {

    private final ProductRepository products;

    private final StorageProfileRepository profiles;

    private final CatalogApiMapper mapper;

    private final CurrentActor currentActor;

    public GetProductProfileUseCase(ProductRepository products, StorageProfileRepository profiles,
            CatalogApiMapper mapper, CurrentActor currentActor) {
        this.products = products;
        this.profiles = profiles;
        this.mapper = mapper;
        this.currentActor = currentActor;
    }

    public StorageProfileResult execute(UUID productId) {
        UUID organizationId = currentActor.requireOrganizationId();
        Product product = products.findOwned(productId, organizationId)
                .orElseThrow(() -> DomainException.of(CatalogErrorCode.PRODUCT_NOT_FOUND));
        StorageProfile profile = profiles.findOwned(product.storageProfileId(), organizationId)
                .orElseThrow(() -> DomainException.of(CatalogErrorCode.PROFILE_NOT_FOUND));
        if (!profile.usable()) {
            throw DomainException.of(CatalogErrorCode.PROFILE_NOT_USABLE);
        }
        return mapper.toResult(profile);
    }
}
