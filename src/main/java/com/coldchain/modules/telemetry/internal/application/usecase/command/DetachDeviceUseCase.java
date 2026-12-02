package com.coldchain.modules.telemetry.internal.application.usecase.command;

import com.coldchain.modules.telemetry.api.dto.AssignmentResult;
import com.coldchain.modules.telemetry.internal.application.mapper.TelemetryApiMapper;
import com.coldchain.modules.telemetry.internal.domain.model.Device;
import com.coldchain.modules.telemetry.internal.domain.model.DeviceAssignment;
import com.coldchain.modules.telemetry.internal.domain.repository.DeviceAssignmentRepository;
import com.coldchain.modules.telemetry.internal.domain.repository.DeviceRepository;
import com.coldchain.modules.telemetry.internal.exception.TelemetryErrorCode;
import com.coldchain.shared.annotation.UseCase;
import com.coldchain.shared.exception.DomainException;
import com.coldchain.shared.security.CurrentActor;
import java.time.Instant;
import java.util.UUID;
import org.springframework.transaction.annotation.Transactional;

@UseCase
public class DetachDeviceUseCase {

    private final DeviceRepository devices;

    private final DeviceAssignmentRepository assignments;

    private final TelemetryApiMapper mapper;

    private final CurrentActor currentActor;

    public DetachDeviceUseCase(DeviceRepository devices, DeviceAssignmentRepository assignments,
            TelemetryApiMapper mapper, CurrentActor currentActor) {
        this.devices = devices;
        this.assignments = assignments;
        this.mapper = mapper;
        this.currentActor = currentActor;
    }

    @Transactional
    public AssignmentResult execute(UUID deviceId, Instant detachedAt) {
        Device device = devices.findOwned(deviceId, currentActor.requireOrganizationId())
                .orElseThrow(() -> DomainException.of(TelemetryErrorCode.DEVICE_NOT_FOUND));
        DeviceAssignment open = assignments.findOpen(device.id())
                .orElseThrow(() -> DomainException.of(TelemetryErrorCode.DEVICE_NOT_ASSIGNED));
        return mapper.toResult(assignments.save(open.detach(detachedAt)));
    }
}
