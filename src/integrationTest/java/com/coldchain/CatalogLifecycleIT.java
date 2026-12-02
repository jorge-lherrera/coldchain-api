package com.coldchain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.coldchain.modules.catalog.api.CatalogApi;
import com.coldchain.modules.catalog.api.ProfileStatus;
import com.coldchain.modules.catalog.api.SiteKind;
import com.coldchain.modules.catalog.api.dto.CreateProductCommand;
import com.coldchain.modules.catalog.api.dto.CreateSiteCommand;
import com.coldchain.modules.catalog.api.dto.CreateStorageProfileCommand;
import com.coldchain.modules.catalog.api.dto.ProductResult;
import com.coldchain.modules.catalog.api.dto.StorageProfileResult;
import com.coldchain.modules.catalog.api.dto.StorageThresholds;
import com.coldchain.modules.catalog.api.dto.UpdateProductCommand;
import com.coldchain.modules.catalog.api.dto.UpdateSiteCommand;
import com.coldchain.modules.catalog.api.dto.UpdateStorageProfileCommand;
import com.coldchain.modules.identity.api.IdentityApi;
import com.coldchain.modules.identity.api.OrganizationKind;
import com.coldchain.modules.identity.api.dto.RegisterOrganizationCommand;
import com.coldchain.modules.identity.api.dto.RegisterOrganizationResult;
import com.coldchain.shared.exception.DomainException;
import com.coldchain.shared.util.RawUuid;
import java.math.BigDecimal;
import java.util.UUID;
import java.util.function.Supplier;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

@IntegrationTest
class CatalogLifecycleIT {

    private static final StorageThresholds FRIDGE = new StorageThresholds(
            new BigDecimal("2.00"), new BigDecimal("8.00"), 30, 120, new BigDecimal("80.00"));

    private static final StorageThresholds TIGHTER = new StorageThresholds(
            new BigDecimal("3.00"), new BigDecimal("7.00"), 20, 90, new BigDecimal("90.00"));

    @Autowired
    private CatalogApi catalog;

    @Autowired
    private IdentityApi identity;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void anActiveProfileRefusesToBeEditedAndIsClonedInstead() {
        RegisterOrganizationResult organization = organization();
        StorageProfileResult draft = as(organization, () -> catalog.createStorageProfile(
                new CreateStorageProfileCommand(organization.organizationId(), code(), "Fridge 2-8", FRIDGE)));
        as(organization, () -> catalog.activateStorageProfile(draft.id()));

        assertRefused(() -> as(organization, () -> catalog.updateStorageProfile(
                new UpdateStorageProfileCommand(draft.id(), "Fridge 2-8 v2", FRIDGE))),
                "PROFILE_IN_USE_CLONE_INSTEAD");

        StorageProfileResult next = as(organization,
                () -> catalog.cloneStorageProfileToNextVersion(draft.id()));

        assertThat(next.version()).isEqualTo(2);
        assertThat(next.status()).isEqualTo(ProfileStatus.DRAFT);
        assertThat(catalog.listStorageProfiles(organization.organizationId(), Pages.FIRST).content())
                .extracting(StorageProfileResult::status)
                .describedAs("the version in use keeps serving shipments until its successor is active")
                .containsExactlyInAnyOrder(ProfileStatus.ACTIVE, ProfileStatus.DRAFT);
    }

    @Test
    void activatingTheNextVersionRetiresThePreviousOneAndMovesItsProducts() {
        RegisterOrganizationResult organization = organization();
        UUID first = activeProfile(organization);
        ProductResult product = as(organization, () -> catalog.createProduct(new CreateProductCommand(
                organization.organizationId(), "SKU-" + code(), "Vaccine", first)));
        StorageProfileResult next = as(organization, () -> catalog.cloneStorageProfileToNextVersion(first));
        as(organization, () -> catalog.updateStorageProfile(
                new UpdateStorageProfileCommand(next.id(), "Fridge 3-7", TIGHTER)));

        as(organization, () -> catalog.activateStorageProfile(next.id()));

        StorageProfileResult frozenFrom = as(organization, () -> catalog.activeProfileOf(product.id()));
        assertThat(frozenFrom.id())
                .describedAs("a product follows its profile to the version that is active now; left on "
                        + "the retired one, every new shipment would freeze thresholds nobody uses")
                .isEqualTo(next.id());
        assertThat(frozenFrom.thresholds().minCelsius()).isEqualByComparingTo(TIGHTER.minCelsius());
        assertThat(frozenFrom.thresholds().maxCelsius()).isEqualByComparingTo(TIGHTER.maxCelsius());
        assertThat(catalog.listStorageProfiles(organization.organizationId(), Pages.FIRST).content())
                .extracting(StorageProfileResult::status)
                .containsExactlyInAnyOrder(ProfileStatus.RETIRED, ProfileStatus.ACTIVE);
    }

    @Test
    void aRetiredVersionNeverComesBackAndADraftIsEditedNotCloned() {
        RegisterOrganizationResult organization = organization();
        UUID first = activeProfile(organization);
        StorageProfileResult next = as(organization, () -> catalog.cloneStorageProfileToNextVersion(first));

        assertRefused(() -> as(organization, () -> catalog.cloneStorageProfileToNextVersion(next.id())),
                "PROFILE_STILL_DRAFT");
        assertRefused(() -> as(organization, () -> catalog.cloneStorageProfileToNextVersion(first)),
                "PROFILE_NEXT_VERSION_PENDING");

        as(organization, () -> catalog.activateStorageProfile(next.id()));

        assertRefused(() -> as(organization, () -> catalog.activateStorageProfile(first)),
                "PROFILE_RETIRED");
        assertRefused(() -> as(organization, () -> catalog.cloneStorageProfileToNextVersion(first)),
                "PROFILE_RETIRED");
    }

    @Test
    void aRetiredSkuCanBeUsedAgainButALiveOneCannot() {
        RegisterOrganizationResult organization = organization();
        UUID profile = activeProfile(organization);
        String sku = "SKU-" + UUID.randomUUID().toString().substring(0, 8);
        ProductResult first = as(organization, () -> catalog.createProduct(
                new CreateProductCommand(organization.organizationId(), sku, "Vaccine A", profile)));

        assertThatThrownBy(() -> catalog.createProduct(
                new CreateProductCommand(organization.organizationId(), sku, "Vaccine B", profile)))
                .describedAs("the database is what makes the SKU unique, not an if in the service")
                .isInstanceOf(DomainException.class)
                .extracting(failure -> ((DomainException) failure).errorCode().name())
                .isEqualTo("SKU_ALREADY_IN_USE");

        as(organization, () -> {
            catalog.retireProduct(first.id());
            return null;
        });

        assertThat(catalog.createProduct(
                new CreateProductCommand(organization.organizationId(), sku, "Vaccine B", profile)).sku())
                .describedAs("a retired row falls out of the function-based index and frees its SKU")
                .isEqualTo(sku);
        assertRefused(() -> as(organization, () -> catalog.productOf(first.id())), "PRODUCT_NOT_FOUND");
    }

    @Test
    void theDatabaseRejectsAnUpsideDownRange() {
        RegisterOrganizationResult organization = organization();

        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO storage_profile (id, organization_id, code, name, profile_version, status,
                        min_celsius, max_celsius, max_single_excursion_minutes,
                        max_cumulative_excursion_minutes, min_coverage_percent, created_at, created_by)
                VALUES (SYS_GUID(), ?, 'UPSIDE-DOWN', 'Upside down', 1, 'DRAFT',
                        8, 2, 10, 20, 95, SYSTIMESTAMP, SYS_GUID())
                """, RawUuid.toBytes(organization.organizationId())))
                .describedAs("two concurrent requests can dodge an if, they cannot dodge a CHECK")
                .hasMessageContaining("CK_STORAGE_PROFILE_RANGE");
    }

    @Test
    void aProductCannotPointAtADraftProfile() {
        RegisterOrganizationResult organization = organization();
        StorageProfileResult draft = catalog.createStorageProfile(new CreateStorageProfileCommand(
                organization.organizationId(), code(), "Still a draft", FRIDGE));

        assertRefused(() -> catalog.createProduct(new CreateProductCommand(organization.organizationId(),
                "SKU-" + UUID.randomUUID().toString().substring(0, 8), "Too early", draft.id())),
                "PROFILE_NOT_USABLE");
    }

    @Test
    void aCatalogIsOnlyVisibleToTheOrganizationThatOwnsIt() {
        RegisterOrganizationResult mine = organization();
        RegisterOrganizationResult theirs = organization();
        activeProfile(mine);

        assertThat(catalog.listStorageProfiles(theirs.organizationId(), Pages.FIRST).content())
                .describedAs("a catalogue that leaks is a price list handed to a competitor")
                .isEmpty();
        assertThat(catalog.listStorageProfiles(mine.organizationId(), Pages.FIRST).content()).hasSize(1);
    }

    @Test
    void anotherOrganizationCannotTouchACatalogueItCanNameById() {
        RegisterOrganizationResult mine = organization();
        RegisterOrganizationResult theirs = organization();
        UUID profile = activeProfile(mine);
        StorageProfileResult draft = as(mine, () -> catalog.createStorageProfile(
                new CreateStorageProfileCommand(mine.organizationId(), code(), "Draft", FRIDGE)));
        ProductResult product = as(mine, () -> catalog.createProduct(new CreateProductCommand(
                mine.organizationId(), "SKU-" + code(), "Vaccine", profile)));
        UUID site = as(mine, () -> catalog.createSite(new CreateSiteCommand(mine.organizationId(), code(),
                "Plant", SiteKind.ORIGIN, new BigDecimal("-34.90"), new BigDecimal("-56.16"),
                "America/Montevideo")).id());
        UUID laxer = activeProfile(theirs);

        assertRefused(() -> as(theirs, () -> catalog.updateProduct(
                new UpdateProductCommand(product.id(), "Renamed", laxer))), "PRODUCT_NOT_FOUND");
        assertRefused(() -> as(theirs, () -> {
            catalog.retireProduct(product.id());
            return null;
        }), "PRODUCT_NOT_FOUND");
        assertRefused(() -> as(theirs, () -> catalog.updateStorageProfile(
                new UpdateStorageProfileCommand(draft.id(), "Laxer", FRIDGE))), "PROFILE_NOT_FOUND");
        assertRefused(() -> as(theirs, () -> catalog.activateStorageProfile(draft.id())),
                "PROFILE_NOT_FOUND");
        assertRefused(() -> as(theirs, () -> catalog.cloneStorageProfileToNextVersion(profile)),
                "PROFILE_NOT_FOUND");
        assertRefused(() -> as(theirs, () -> catalog.updateSite(new UpdateSiteCommand(site, "Moved",
                new BigDecimal("0.00"), new BigDecimal("0.00"), "UTC"))), "SITE_NOT_FOUND");
        assertRefused(() -> catalog.createProduct(new CreateProductCommand(theirs.organizationId(),
                "SKU-" + code(), "Borrowed profile", profile)), "PROFILE_NOT_FOUND");
        assertRefused(() -> as(mine, () -> catalog.updateProduct(
                new UpdateProductCommand(product.id(), "Repointed", laxer))), "PROFILE_NOT_FOUND");
    }

    private UUID activeProfile(RegisterOrganizationResult organization) {
        StorageProfileResult draft = catalog.createStorageProfile(new CreateStorageProfileCommand(
                organization.organizationId(), code(), "Fridge 2-8", FRIDGE));
        return as(organization, () -> catalog.activateStorageProfile(draft.id()).id());
    }

    private static <T> T as(RegisterOrganizationResult organization, Supplier<T> work) {
        return ActingAs.user(organization.administratorId(), organization.organizationId(), work);
    }

    private static void assertRefused(ThrowingCallable call, String errorCode) {
        assertThatThrownBy(call)
                .isInstanceOf(DomainException.class)
                .extracting(failure -> ((DomainException) failure).errorCode().name())
                .isEqualTo(errorCode);
    }

    private RegisterOrganizationResult organization() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        return identity.registerOrganization(new RegisterOrganizationCommand(
                "TAX-" + suffix, "Catalog Labs S.A.", "Catalog", OrganizationKind.LAB, "UY",
                "admin-" + suffix + "@catalog.test", "Catalog Admin", "Catalog!Secret42"));
    }

    private static String code() {
        return "PROF-" + UUID.randomUUID().toString().substring(0, 8);
    }
}
