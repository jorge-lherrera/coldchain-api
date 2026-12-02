package com.coldchain.modules.shipment.internal.application.usecase.command;

import com.coldchain.modules.shipment.api.CustodyEventKind;
import com.coldchain.modules.shipment.api.dto.ShipmentResult;
import com.coldchain.modules.shipment.api.event.ShipmentClosed;
import com.coldchain.modules.shipment.internal.application.CustodyLog;
import com.coldchain.modules.shipment.internal.application.mapper.ShipmentApiMapper;
import com.coldchain.modules.shipment.internal.domain.model.Shipment;
import com.coldchain.modules.shipment.internal.domain.repository.ShipmentRepository;
import com.coldchain.modules.shipment.internal.exception.ShipmentErrorCode;
import com.coldchain.modules.telemetry.api.TelemetryApi;
import com.coldchain.shared.annotation.UseCase;
import com.coldchain.shared.exception.DomainException;
import com.coldchain.shared.security.CurrentActor;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.annotation.Transactional;

@UseCase
public class DeliverShipmentUseCase {

    private final ShipmentRepository shipments;

    private final TelemetryApi telemetry;

    private final CustodyLog custodyLog;

    private final ShipmentApiMapper mapper;

    private final ApplicationEventPublisher events;

    private final CurrentActor currentActor;

    private final Clock clock;

    public DeliverShipmentUseCase(ShipmentRepository shipments, TelemetryApi telemetry, CustodyLog custodyLog, ShipmentApiMapper mapper, ApplicationEventPublisher events,
            CurrentActor currentActor, Clock clock) {
        this.shipments = shipments;
        this.telemetry = telemetry;
        this.custodyLog = custodyLog;
        this.mapper = mapper;
        this.events = events;
        this.currentActor = currentActor;
        this.clock = clock;
    }

    @Transactional
    public ShipmentResult execute(UUID shipmentId) {
        Shipment shipment = shipments.findVisible(shipmentId, currentActor.requireOrganizationId())
                .orElseThrow(() -> DomainException.of(ShipmentErrorCode.SHIPMENT_NOT_FOUND));
        if (!shipment.consigneeOrganizationId().equals(currentActor.requireOrganizationId())) {
            throw DomainException.of(ShipmentErrorCode.NOT_THE_CONSIGNEE);
        }
        Instant now = clock.instant();
        Shipment moved;
        try {
            moved = shipments.save(shipment.deliver(now));
        } catch (IllegalStateException refused) {
            throw DomainException.of(ShipmentErrorCode.ILLEGAL_TRANSITION, refused.getMessage());
        }
        telemetry.closeMonitoringOf(moved.id(), now);
        custodyLog.append(moved.id(), CustodyEventKind.DELIVERED, null,
                moved.currentCustodianOrganizationId(), moved.destinationSiteId(),
                currentActor.requireId(), now);
        events.publishEvent(new ShipmentClosed(moved.id(), moved.organizationId(),
                moved.status(), now));
        return mapper.toResult(moved);
    }
}
