package com.coldchain.modules.catalog.internal.application.usecase.query;

import com.coldchain.modules.catalog.api.dto.SiteResult;
import com.coldchain.modules.catalog.internal.application.mapper.CatalogApiMapper;
import com.coldchain.modules.catalog.internal.domain.repository.SiteRepository;
import com.coldchain.modules.catalog.internal.exception.CatalogErrorCode;
import com.coldchain.shared.annotation.UseCase;
import com.coldchain.shared.exception.DomainException;
import com.coldchain.shared.security.CurrentActor;
import java.util.UUID;

@UseCase
public class GetSiteUseCase {

    private final SiteRepository sites;

    private final CatalogApiMapper mapper;

    private final CurrentActor currentActor;

    public GetSiteUseCase(SiteRepository sites, CatalogApiMapper mapper, CurrentActor currentActor) {
        this.sites = sites;
        this.mapper = mapper;
        this.currentActor = currentActor;
    }

    public SiteResult execute(UUID siteId) {
        return sites.findOwned(siteId, currentActor.requireOrganizationId()).map(mapper::toResult)
                .orElseThrow(() -> DomainException.of(CatalogErrorCode.SITE_NOT_FOUND));
    }
}
