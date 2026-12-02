package com.coldchain.modules.shipment.internal.application.usecase.command;

import com.coldchain.modules.shipment.internal.domain.model.HandoffRequest;
import com.coldchain.modules.shipment.internal.domain.repository.HandoffRequestRepository;
import com.coldchain.modules.shipment.internal.exception.ShipmentErrorCode;
import com.coldchain.shared.annotation.UseCase;
import com.coldchain.shared.exception.DomainException;
import com.coldchain.shared.security.CurrentActor;
import java.time.Clock;
import java.util.UUID;
import org.springframework.transaction.annotation.Transactional;

@UseCase
public class RejectHandoffUseCase {

    private final HandoffRequestRepository handoffs;

    private final CurrentActor currentActor;

    private final Clock clock;

    public RejectHandoffUseCase(HandoffRequestRepository handoffs, CurrentActor currentActor,
            Clock clock) {
        this.handoffs = handoffs;
        this.currentActor = currentActor;
        this.clock = clock;
    }

    @Transactional
    public void execute(UUID shipmentId) {
        UUID organizationId = currentActor.requireOrganizationId();
        HandoffRequest pending = handoffs.findPending(shipmentId)
                .filter(request -> request.fromOrganizationId().equals(organizationId)
                        || request.toOrganizationId().equals(organizationId))
                .orElseThrow(() -> DomainException.of(ShipmentErrorCode.HANDOFF_NOT_FOUND));
        handoffs.save(pending.reject(clock.instant()));
    }
}
