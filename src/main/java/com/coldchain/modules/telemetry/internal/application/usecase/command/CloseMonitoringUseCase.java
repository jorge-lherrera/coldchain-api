package com.coldchain.modules.telemetry.internal.application.usecase.command;

import com.coldchain.modules.telemetry.internal.domain.model.DeviceAssignment;
import com.coldchain.modules.telemetry.internal.domain.repository.DeviceAssignmentRepository;
import com.coldchain.shared.annotation.UseCase;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.transaction.annotation.Transactional;

@UseCase
public class CloseMonitoringUseCase {

    private final DeviceAssignmentRepository assignments;

    public CloseMonitoringUseCase(DeviceAssignmentRepository assignments) {
        this.assignments = assignments;
    }

    @Transactional
    public void execute(UUID shipmentId, Instant closedAt) {
        for (DeviceAssignment open : assignments.findOpenOfShipment(shipmentId)) {
            Instant earliestClose = open.attachedAt().plus(1, ChronoUnit.MICROS);
            assignments.save(open.detach(closedAt.isBefore(earliestClose) ? earliestClose : closedAt));
        }
    }
}
