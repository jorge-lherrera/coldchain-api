package com.coldchain.modules.catalog.internal.domain.repository;

import com.coldchain.modules.catalog.internal.domain.model.Product;
import com.coldchain.shared.pagination.PageCriteria;
import com.coldchain.shared.pagination.PagedResult;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ProductRepository {

    Product save(Product product);

    Optional<Product> findOwned(UUID id, UUID organizationId);

    List<Product> findUsing(UUID storageProfileId);

    PagedResult<Product> findByOrganization(UUID organizationId, PageCriteria criteria);

    long countUsing(UUID storageProfileId);
}
