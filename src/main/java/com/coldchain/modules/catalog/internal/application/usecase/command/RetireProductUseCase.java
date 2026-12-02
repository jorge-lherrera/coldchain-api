package com.coldchain.modules.catalog.internal.application.usecase.command;

import com.coldchain.modules.catalog.internal.domain.model.Product;
import com.coldchain.modules.catalog.internal.domain.repository.ProductRepository;
import com.coldchain.modules.catalog.internal.exception.CatalogErrorCode;
import com.coldchain.shared.annotation.UseCase;
import com.coldchain.shared.exception.DomainException;
import com.coldchain.shared.security.CurrentActor;
import java.time.Clock;
import java.util.UUID;
import org.springframework.transaction.annotation.Transactional;

@UseCase
public class RetireProductUseCase {

    private final ProductRepository products;

    private final CurrentActor currentActor;

    private final Clock clock;

    public RetireProductUseCase(ProductRepository products, CurrentActor currentActor, Clock clock) {
        this.products = products;
        this.currentActor = currentActor;
        this.clock = clock;
    }

    @Transactional
    public void execute(UUID productId) {
        Product product = products.findOwned(productId, currentActor.requireOrganizationId())
                .orElseThrow(() -> DomainException.of(CatalogErrorCode.PRODUCT_NOT_FOUND));
        products.save(product.retire(clock.instant()));
    }
}
