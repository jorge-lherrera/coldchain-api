package com.coldchain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.coldchain.modules.catalog.api.CatalogApi;
import com.coldchain.modules.catalog.api.SiteKind;
import com.coldchain.modules.catalog.api.dto.CreateProductCommand;
import com.coldchain.modules.catalog.api.dto.CreateSiteCommand;
import com.coldchain.modules.catalog.api.dto.CreateStorageProfileCommand;
import com.coldchain.modules.catalog.api.dto.StorageProfileResult;
import com.coldchain.modules.catalog.api.dto.StorageThresholds;
import com.coldchain.modules.compliance.api.ComplianceApi;
import com.coldchain.modules.compliance.api.dto.CertificateResult;
import com.coldchain.modules.identity.api.IdentityApi;
import com.coldchain.modules.identity.api.OrganizationKind;
import com.coldchain.modules.identity.api.dto.RegisterOrganizationCommand;
import com.coldchain.modules.identity.api.dto.RegisterOrganizationResult;
import com.coldchain.modules.shipment.api.Participation;
import com.coldchain.modules.shipment.api.ShipmentApi;
import com.coldchain.modules.shipment.api.ShipmentStatus;
import com.coldchain.modules.shipment.api.dto.AddParticipantCommand;
import com.coldchain.modules.shipment.api.dto.CreateShipmentCommand;
import com.coldchain.modules.shipment.api.dto.DispatchShipmentCommand;
import com.coldchain.modules.shipment.api.dto.OpenHandoffCommand;
import com.coldchain.modules.shipment.api.dto.OpenHandoffResult;
import com.coldchain.modules.shipment.api.dto.ShipmentLineCommand;
import com.coldchain.modules.shipment.api.dto.ShipmentResult;
import com.coldchain.modules.telemetry.api.TelemetryApi;
import com.coldchain.modules.telemetry.api.dto.DeviceResult;
import com.coldchain.modules.telemetry.api.dto.IngestBatchCommand;
import com.coldchain.modules.telemetry.api.dto.ReadingCommand;
import com.coldchain.modules.telemetry.api.dto.RegisterDeviceCommand;
import com.coldchain.shared.exception.DomainException;
import com.coldchain.shared.util.RawUuid;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

@IntegrationTest
class ShipmentAuthorityIT {

    private static final StorageThresholds FRIDGE = new StorageThresholds(
            new BigDecimal("2.00"), new BigDecimal("8.00"), 30, 120, new BigDecimal("80.00"));

    private static final StorageThresholds TIGHTER = new StorageThresholds(
            new BigDecimal("3.00"), new BigDecimal("7.00"), 20, 90, new BigDecimal("90.00"));

    private static final StorageThresholds FREEZER = new StorageThresholds(
            new BigDecimal("-25.00"), new BigDecimal("-15.00"), 15, 60, new BigDecimal("80.00"));

    @Autowired
    private ShipmentApi shipments;

    @Autowired
    private TelemetryApi telemetry;

    @Autowired
    private CatalogApi catalog;

    @Autowired
    private ComplianceApi compliance;

    @Autowired
    private IdentityApi identity;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void eachStepOfTheJourneyHasOneOwner() {
        RegisterOrganizationResult shipper = organization("shipper");
        RegisterOrganizationResult consignee = organization("consignee");
        RegisterOrganizationResult observer = organization("observer");
        DeviceResult device = deviceOf(shipper);
        ShipmentResult draft = draft(shipper, consignee, product(shipper, FRIDGE));
        as(shipper, () -> shipments.addParticipant(new AddParticipantCommand(draft.id(),
                observer.organizationId(), Participation.OBSERVER)));

        assertRefused(() -> as(consignee, () -> shipments.dispatchShipment(
                new DispatchShipmentCommand(draft.id(), device.id()))), "NOT_THE_SHIPPER_FOR_DEPARTURE");
        as(shipper, () -> shipments.dispatchShipment(new DispatchShipmentCommand(draft.id(), device.id())));

        assertRefused(() -> as(observer, () -> shipments.arriveShipment(draft.id())), "NOT_THE_CUSTODIAN");
        as(shipper, () -> shipments.arriveShipment(draft.id()));

        assertRefused(() -> as(observer, () -> shipments.deliverShipment(draft.id())), "NOT_THE_CONSIGNEE");
        assertRefused(() -> as(shipper, () -> shipments.deliverShipment(draft.id())), "NOT_THE_CONSIGNEE");
        ShipmentResult delivered = as(consignee, () -> shipments.deliverShipment(draft.id()));

        assertThat(delivered.status()).isEqualTo(ShipmentStatus.DELIVERED);
        ShipmentResult next = draft(shipper, consignee, product(shipper, FRIDGE));
        assertThat(as(shipper, () -> shipments.dispatchShipment(
                new DispatchShipmentCommand(next.id(), device.id()))).status())
                .describedAs("delivering closes the device's window, so the sensor is free for the "
                        + "next journey without anybody remembering to detach it")
                .isEqualTo(ShipmentStatus.IN_TRANSIT);
    }

    @Test
    void theConsigneeCannotCancelTheShippersDraft() {
        RegisterOrganizationResult shipper = organization("shipper");
        RegisterOrganizationResult consignee = organization("consignee");
        ShipmentResult draft = draft(shipper, consignee, product(shipper, FRIDGE));

        assertRefused(() -> as(consignee, () -> shipments.cancelShipment(draft.id())),
                "NOT_THE_SHIPPER_FOR_DEPARTURE");
        assertThat(as(shipper, () -> shipments.cancelShipment(draft.id())).status())
                .isEqualTo(ShipmentStatus.CANCELLED);
    }

    @Test
    void thePartiesTheJourneyNeedsStayAndAreNotAddedLater() {
        RegisterOrganizationResult shipper = organization("shipper");
        RegisterOrganizationResult consignee = organization("consignee");
        RegisterOrganizationResult other = organization("other");
        ShipmentResult draft = draft(shipper, consignee, product(shipper, FRIDGE));

        assertRefused(() -> as(shipper, () -> {
            shipments.revokeParticipant(draft.id(), shipper.organizationId());
            return null;
        }), "PARTICIPANT_NOT_REVOCABLE");
        assertRefused(() -> as(shipper, () -> {
            shipments.revokeParticipant(draft.id(), consignee.organizationId());
            return null;
        }), "PARTICIPANT_NOT_REVOCABLE");
        assertRefused(() -> as(shipper, () -> shipments.addParticipant(new AddParticipantCommand(
                draft.id(), other.organizationId(), Participation.SHIPPER))), "PARTICIPATION_NOT_GRANTABLE");
        assertRefused(() -> as(shipper, () -> shipments.addParticipant(new AddParticipantCommand(
                draft.id(), other.organizationId(), Participation.CONSIGNEE))), "PARTICIPATION_NOT_GRANTABLE");
        assertRefused(() -> as(shipper, () -> shipments.addParticipant(new AddParticipantCommand(
                draft.id(), UUID.randomUUID(), Participation.OBSERVER))), "ORGANIZATION_NOT_FOUND");
    }

    @Test
    void onlyTheTwoEndsOfAHandoffCanCancelIt() {
        RegisterOrganizationResult shipper = organization("shipper");
        RegisterOrganizationResult consignee = organization("consignee");
        RegisterOrganizationResult carrier = organization("carrier");
        RegisterOrganizationResult stranger = organization("stranger");
        ShipmentResult dispatched = dispatched(shipper, consignee);
        as(shipper, () -> shipments.openHandoff(new OpenHandoffCommand(dispatched.id(), carrier.organizationId())));

        assertRefused(() -> as(stranger, () -> {
            shipments.rejectHandoff(dispatched.id());
            return null;
        }), "HANDOFF_NOT_FOUND");
        assertRefused(() -> as(consignee, () -> {
            shipments.rejectHandoff(dispatched.id());
            return null;
        }), "HANDOFF_NOT_FOUND");

        as(carrier, () -> {
            shipments.rejectHandoff(dispatched.id());
            return null;
        });
    }

    @Test
    void anExpiredHandoffDoesNotBlockTheNextOne() {
        RegisterOrganizationResult shipper = organization("shipper");
        RegisterOrganizationResult consignee = organization("consignee");
        RegisterOrganizationResult carrier = organization("carrier");
        ShipmentResult dispatched = dispatched(shipper, consignee);
        as(shipper, () -> shipments.openHandoff(new OpenHandoffCommand(dispatched.id(), carrier.organizationId())));
        jdbc.update("UPDATE handoff_request SET expires_at = SYSTIMESTAMP - INTERVAL '1' HOUR "
                + "WHERE shipment_id = ?", RawUuid.toBytes(dispatched.id()));

        OpenHandoffResult next = as(shipper, () -> shipments.openHandoff(
                new OpenHandoffCommand(dispatched.id(), carrier.organizationId())));

        assertThat(next.code())
                .describedAs("a code nobody used in time must not hold the shipment's one pending slot")
                .isNotBlank();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM handoff_request WHERE shipment_id = ? "
                + "AND status = 'EXPIRED'", Integer.class, RawUuid.toBytes(dispatched.id()))).isEqualTo(1);
    }

    @Test
    void aShipmentCarriesOnlyTheShippersOwnCatalogueAndDevice() {
        RegisterOrganizationResult shipper = organization("shipper");
        RegisterOrganizationResult consignee = organization("consignee");
        RegisterOrganizationResult stranger = organization("stranger");
        UUID theirProduct = product(stranger, FRIDGE);
        UUID theirSite = site(stranger);
        UUID mySite = site(shipper);
        UUID myProduct = product(shipper, FRIDGE);
        DeviceResult theirDevice = deviceOf(stranger);

        assertRefused(() -> as(shipper, () -> shipments.createShipment(new CreateShipmentCommand(
                shipper.organizationId(), code("SHP"), mySite, mySite, consignee.organizationId(),
                List.of(line(theirProduct))))), "PRODUCT_NOT_FOUND");
        assertRefused(() -> as(shipper, () -> shipments.createShipment(new CreateShipmentCommand(
                shipper.organizationId(), code("SHP"), theirSite, mySite, consignee.organizationId(),
                List.of(line(myProduct))))), "SITE_NOT_FOUND");
        ShipmentResult draft = draft(shipper, consignee, myProduct);
        assertRefused(() -> as(shipper, () -> shipments.dispatchShipment(
                new DispatchShipmentCommand(draft.id(), theirDevice.id()))), "DEVICE_NOT_FOUND");
    }

    @Test
    void aDeviceAnswersOnlyToTheOrganizationThatOwnsIt() {
        RegisterOrganizationResult shipper = organization("shipper");
        RegisterOrganizationResult consignee = organization("consignee");
        RegisterOrganizationResult stranger = organization("stranger");
        DeviceResult device = deviceOf(shipper);
        ShipmentResult draft = draft(shipper, consignee, product(shipper, FRIDGE));
        ShipmentResult dispatched = as(shipper, () -> shipments.dispatchShipment(
                new DispatchShipmentCommand(draft.id(), device.id())));

        assertRefused(() -> telemetry.ingestBatch(new IngestBatchCommand(stranger.organizationId(),
                device.id(), "batch-" + UUID.randomUUID(), steady(dispatched.dispatchedAt()))),
                "DEVICE_NOT_FOUND");
        assertRefused(() -> as(consignee, () -> telemetry.detachDevice(device.id(), Instant.now())),
                "DEVICE_NOT_FOUND");
        assertThat(as(shipper, () -> telemetry.detachDevice(device.id(), Instant.now())).detachedAt())
                .isNotNull();
    }

    @Test
    void anIdempotencyKeyBelongsToTheOrganizationThatSentIt() {
        RegisterOrganizationResult first = organization("first");
        RegisterOrganizationResult second = organization("second");
        RegisterOrganizationResult consignee = organization("consignee");
        DeviceResult firstDevice = deviceOf(first);
        DeviceResult secondDevice = deviceOf(second);
        ShipmentResult firstDraft = draft(first, consignee, product(first, FRIDGE));
        ShipmentResult secondDraft = draft(second, consignee, product(second, FRIDGE));
        ShipmentResult firstShipment = as(first, () -> shipments.dispatchShipment(
                new DispatchShipmentCommand(firstDraft.id(), firstDevice.id())));
        ShipmentResult secondShipment = as(second, () -> shipments.dispatchShipment(
                new DispatchShipmentCommand(secondDraft.id(), secondDevice.id())));
        String key = "batch-" + UUID.randomUUID();

        telemetry.ingestBatch(new IngestBatchCommand(first.organizationId(), firstDevice.id(), key,
                steady(firstShipment.dispatchedAt())));

        assertThat(telemetry.ingestBatch(new IngestBatchCommand(second.organizationId(), secondDevice.id(),
                key, steady(secondShipment.dispatchedAt()))).acceptedCount())
                .describedAs("another tenant choosing the same key must not have its readings dropped "
                        + "as a replay of a batch it never sent")
                .isEqualTo(13);
    }

    @Test
    void linesThatNoSingleRangeSatisfiesCannotTravelTogether() {
        RegisterOrganizationResult shipper = organization("shipper");
        RegisterOrganizationResult consignee = organization("consignee");
        ShipmentResult draft = draft(shipper, consignee, product(shipper, FRIDGE), product(shipper, FREEZER));

        assertRefused(() -> as(shipper, () -> shipments.dispatchShipment(
                new DispatchShipmentCommand(draft.id(), deviceOf(shipper).id()))), "PROFILES_DO_NOT_OVERLAP");
    }

    @Test
    void theStrictestRangeOfTheLinesIsWhatTravels() {
        RegisterOrganizationResult shipper = organization("shipper");
        RegisterOrganizationResult consignee = organization("consignee");
        ShipmentResult draft = draft(shipper, consignee, product(shipper, FRIDGE), product(shipper, TIGHTER));

        ShipmentResult dispatched = as(shipper, () -> shipments.dispatchShipment(
                new DispatchShipmentCommand(draft.id(), deviceOf(shipper).id())));

        assertThat(dispatched.thresholds().minCelsius()).isEqualByComparingTo("3.00");
        assertThat(dispatched.thresholds().maxCelsius()).isEqualByComparingTo("7.00");
        assertThat(dispatched.thresholds().maxSingleExcursionMinutes()).isEqualTo(20);
        assertThat(dispatched.thresholds().maxCumulativeExcursionMinutes()).isEqualTo(90);
        assertThat(dispatched.thresholds().minCoveragePercent()).isEqualByComparingTo("90.00");
    }

    @Test
    void theConsigneeIsJudgedAgainstTheSameSeriesAsTheShipper() {
        RegisterOrganizationResult shipper = organization("shipper");
        RegisterOrganizationResult consignee = organization("consignee");
        DeviceResult device = deviceOf(shipper);
        ShipmentResult draft = draft(shipper, consignee, product(shipper, FRIDGE));
        ShipmentResult dispatched = as(shipper, () -> shipments.dispatchShipment(
                new DispatchShipmentCommand(draft.id(), device.id())));
        telemetry.ingestBatch(new IngestBatchCommand(shipper.organizationId(), device.id(),
                "batch-" + UUID.randomUUID(), steady(dispatched.dispatchedAt())));

        CertificateResult byShipper = as(shipper,
                () -> compliance.issueCertificate(dispatched.id(), shipper.organizationId()));
        CertificateResult byConsignee = as(consignee,
                () -> compliance.issueCertificate(dispatched.id(), consignee.organizationId()));

        assertThat(byConsignee.verdict())
                .describedAs("the gateway that sent the readings belongs to the shipper; the consignee "
                        + "re-issuing the certificate must not see an empty series and turn a pass into "
                        + "a failure")
                .isEqualTo(byShipper.verdict());
        assertThat(byConsignee.coveragePercent()).isEqualByComparingTo(byShipper.coveragePercent());
        assertThat(telemetry.seriesOf(dispatched.id()).points()).hasSize(13);
    }

    private ShipmentResult dispatched(RegisterOrganizationResult shipper, RegisterOrganizationResult consignee) {
        ShipmentResult draft = draft(shipper, consignee, product(shipper, FRIDGE));
        return as(shipper, () -> shipments.dispatchShipment(
                new DispatchShipmentCommand(draft.id(), deviceOf(shipper).id())));
    }

    private ShipmentResult draft(RegisterOrganizationResult shipper, RegisterOrganizationResult consignee,
            UUID... products) {
        UUID origin = site(shipper);
        UUID destination = site(shipper);
        List<ShipmentLineCommand> lines = new ArrayList<>();
        for (UUID product : products) {
            lines.add(line(product));
        }
        return as(shipper, () -> shipments.createShipment(new CreateShipmentCommand(shipper.organizationId(),
                code("SHP"), origin, destination, consignee.organizationId(), lines)));
    }

    private UUID product(RegisterOrganizationResult owner, StorageThresholds thresholds) {
        StorageProfileResult profile = catalog.createStorageProfile(new CreateStorageProfileCommand(
                owner.organizationId(), code("PROF"), "Profile", thresholds));
        as(owner, () -> catalog.activateStorageProfile(profile.id()));
        return catalog.createProduct(new CreateProductCommand(owner.organizationId(), code("SKU"),
                "Vaccine", profile.id())).id();
    }

    private UUID site(RegisterOrganizationResult owner) {
        return catalog.createSite(new CreateSiteCommand(owner.organizationId(), code("SITE"), "Site",
                SiteKind.ORIGIN, new BigDecimal("-34.90"), new BigDecimal("-56.16"),
                "America/Montevideo")).id();
    }

    private DeviceResult deviceOf(RegisterOrganizationResult owner) {
        return telemetry.registerDevice(new RegisterDeviceCommand(owner.organizationId(), code("SN"),
                "Tag-1", "1.4.2", 300, Instant.now().minus(30, ChronoUnit.DAYS)));
    }

    private static ShipmentLineCommand line(UUID product) {
        return new ShipmentLineCommand(product, new BigDecimal("10.000"), "BOX");
    }

    private static List<ReadingCommand> steady(Instant from) {
        List<ReadingCommand> readings = new ArrayList<>();
        for (int minute = 0; minute <= 60; minute += 5) {
            readings.add(new ReadingCommand(from.plus(minute, ChronoUnit.MINUTES), new BigDecimal("4.50")));
        }
        return readings;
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

    private RegisterOrganizationResult organization(String who) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        return identity.registerOrganization(new RegisterOrganizationCommand(
                "TAX-" + suffix, who + " S.A.", who, OrganizationKind.CARRIER, "UY",
                who + "-" + suffix + "@authority.test", who + " Admin", "Authority!Secret42"));
    }

    private static String code(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }
}
