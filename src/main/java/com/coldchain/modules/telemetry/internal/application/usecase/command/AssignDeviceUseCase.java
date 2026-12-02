package com.coldchain.modules.telemetry.internal.application.usecase.command;

import com.coldchain.modules.telemetry.api.dto.AssignDeviceCommand;
import com.coldchain.modules.telemetry.api.dto.AssignmentResult;
import com.coldchain.modules.telemetry.internal.application.mapper.TelemetryApiMapper;
import com.coldchain.modules.telemetry.internal.domain.model.Device;
import com.coldchain.modules.telemetry.internal.domain.repository.DeviceAssignmentRepository;
import com.coldchain.modules.telemetry.internal.domain.repository.DeviceRepository;
import com.coldchain.modules.telemetry.internal.exception.TelemetryErrorCode;
import com.coldchain.shared.annotation.UseCase;
import com.coldchain.shared.exception.DomainException;
import com.coldchain.shared.security.CurrentActor;

@UseCase
public class AssignDeviceUseCase {

    private final DeviceRepository devices;

    private final DeviceAssignmentRepository assignments;

    private final TelemetryApiMapper mapper;

    private final CurrentActor currentActor;

    public AssignDeviceUseCase(DeviceRepository devices, DeviceAssignmentRepository assignments,
            TelemetryApiMapper mapper, CurrentActor currentActor) {
        this.devices = devices;
        this.assignments = assignments;
        this.mapper = mapper;
        this.currentActor = currentActor;
    }

    public AssignmentResult execute(AssignDeviceCommand command) {
        Device device = devices.findOwned(command.deviceId(), currentActor.requireOrganizationId())
                .orElseThrow(() -> DomainException.of(TelemetryErrorCode.DEVICE_NOT_FOUND));
        return assignments.findOpen(device.id())
                .filter(open -> open.shipmentId().equals(command.shipmentId()))
                .map(mapper::toResult)
                .orElseThrow(() -> DomainException.of(TelemetryErrorCode.ASSIGNMENT_OPENS_AT_DISPATCH));
    }
}
