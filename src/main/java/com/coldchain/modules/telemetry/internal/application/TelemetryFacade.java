package com.coldchain.modules.telemetry.internal.application;

import com.coldchain.modules.telemetry.api.TelemetryApi;
import com.coldchain.modules.telemetry.api.dto.AssignDeviceCommand;
import com.coldchain.modules.telemetry.api.dto.AssignmentResult;
import com.coldchain.modules.telemetry.api.dto.DeviceResult;
import com.coldchain.modules.telemetry.api.dto.ExcursionWindowResult;
import com.coldchain.modules.telemetry.api.dto.IngestBatchCommand;
import com.coldchain.modules.telemetry.api.dto.IngestBatchResult;
import com.coldchain.modules.telemetry.api.dto.RegisterDeviceCommand;
import com.coldchain.modules.telemetry.api.dto.SeriesResult;
import com.coldchain.modules.telemetry.internal.application.usecase.command.AssignDeviceUseCase;
import com.coldchain.modules.telemetry.internal.application.usecase.command.CloseMonitoringUseCase;
import com.coldchain.modules.telemetry.internal.application.usecase.command.DetachDeviceUseCase;
import com.coldchain.modules.telemetry.internal.application.usecase.command.IngestBatchUseCase;
import com.coldchain.modules.telemetry.internal.application.usecase.command.OpenMonitoringUseCase;
import com.coldchain.modules.telemetry.internal.application.usecase.command.RegisterDeviceUseCase;
import com.coldchain.modules.telemetry.internal.application.usecase.query.ExcursionWindowUseCase;
import com.coldchain.modules.telemetry.internal.application.usecase.query.GetDeviceUseCase;
import com.coldchain.modules.telemetry.internal.application.usecase.query.GetOwnedDeviceUseCase;
import com.coldchain.modules.telemetry.internal.application.usecase.query.ListDevicesUseCase;
import com.coldchain.modules.telemetry.internal.application.usecase.query.QuerySeriesUseCase;
import com.coldchain.shared.pagination.PageCriteria;
import com.coldchain.shared.pagination.PagedResult;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class TelemetryFacade implements TelemetryApi {

    private final RegisterDeviceUseCase registerDevice;

    private final AssignDeviceUseCase assignDevice;

    private final OpenMonitoringUseCase openMonitoring;

    private final CloseMonitoringUseCase closeMonitoring;

    private final GetOwnedDeviceUseCase getOwnedDevice;

    private final DetachDeviceUseCase detachDevice;

    private final IngestBatchUseCase ingestBatch;

    private final ListDevicesUseCase listDevices;

    private final GetDeviceUseCase getDevice;

    private final QuerySeriesUseCase querySeries;

    private final ExcursionWindowUseCase excursionWindow;

    public TelemetryFacade(RegisterDeviceUseCase registerDevice, AssignDeviceUseCase assignDevice,
            OpenMonitoringUseCase openMonitoring, CloseMonitoringUseCase closeMonitoring,
            GetOwnedDeviceUseCase getOwnedDevice, DetachDeviceUseCase detachDevice,
            IngestBatchUseCase ingestBatch, ListDevicesUseCase listDevices, GetDeviceUseCase getDevice,
            QuerySeriesUseCase querySeries, ExcursionWindowUseCase excursionWindow) {
        this.registerDevice = registerDevice;
        this.assignDevice = assignDevice;
        this.openMonitoring = openMonitoring;
        this.closeMonitoring = closeMonitoring;
        this.getOwnedDevice = getOwnedDevice;
        this.detachDevice = detachDevice;
        this.ingestBatch = ingestBatch;
        this.listDevices = listDevices;
        this.getDevice = getDevice;
        this.querySeries = querySeries;
        this.excursionWindow = excursionWindow;
    }

    @Override
    public DeviceResult registerDevice(RegisterDeviceCommand command) {
        return registerDevice.execute(command);
    }

    @Override
    public AssignmentResult assignDevice(AssignDeviceCommand command) {
        return assignDevice.execute(command);
    }

    @Override
    public AssignmentResult openMonitoring(AssignDeviceCommand command) {
        return openMonitoring.execute(command);
    }

    @Override
    public void closeMonitoringOf(UUID shipmentId, Instant closedAt) {
        closeMonitoring.execute(shipmentId, closedAt);
    }

    @Override
    public AssignmentResult detachDevice(UUID deviceId, Instant detachedAt) {
        return detachDevice.execute(deviceId, detachedAt);
    }

    @Override
    public DeviceResult deviceOf(UUID deviceId) {
        return getDevice.execute(deviceId);
    }

    @Override
    public DeviceResult deviceOf(UUID deviceId, UUID organizationId) {
        return getOwnedDevice.execute(deviceId, organizationId);
    }

    @Override
    public IngestBatchResult ingestBatch(IngestBatchCommand command) {
        return ingestBatch.execute(command);
    }

    @Override
    public PagedResult<DeviceResult> listDevices(UUID organizationId, PageCriteria criteria) {
        return listDevices.execute(organizationId, criteria);
    }

    @Override
    public SeriesResult seriesOf(UUID shipmentId, UUID organizationId) {
        return querySeries.execute(shipmentId);
    }

    @Override
    public SeriesResult seriesOf(UUID shipmentId) {
        return querySeries.execute(shipmentId);
    }

    @Override
    public ExcursionWindowResult excursionWindowOf(UUID shipmentId, UUID excursionId,
            Duration margin) {
        return excursionWindow.execute(shipmentId, excursionId, margin);
    }
}
