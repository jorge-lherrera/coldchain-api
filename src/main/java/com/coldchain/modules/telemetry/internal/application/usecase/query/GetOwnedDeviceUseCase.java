package com.coldchain.modules.telemetry.internal.application.usecase.query;

import com.coldchain.modules.telemetry.api.dto.DeviceResult;
import com.coldchain.modules.telemetry.internal.application.mapper.TelemetryApiMapper;
import com.coldchain.modules.telemetry.internal.domain.repository.DeviceRepository;
import com.coldchain.modules.telemetry.internal.exception.TelemetryErrorCode;
import com.coldchain.shared.annotation.UseCase;
import com.coldchain.shared.exception.DomainException;
import java.util.UUID;

@UseCase
public class GetOwnedDeviceUseCase {

    private final DeviceRepository devices;

    private final TelemetryApiMapper mapper;

    public GetOwnedDeviceUseCase(DeviceRepository devices, TelemetryApiMapper mapper) {
        this.devices = devices;
        this.mapper = mapper;
    }

    public DeviceResult execute(UUID deviceId, UUID organizationId) {
        return devices.findOwned(deviceId, organizationId).map(mapper::toResult)
                .orElseThrow(() -> DomainException.of(TelemetryErrorCode.DEVICE_NOT_FOUND));
    }
}
