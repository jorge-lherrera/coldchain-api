package com.coldchain.modules.telemetry.api;

import com.coldchain.modules.telemetry.api.dto.AssignDeviceCommand;
import com.coldchain.modules.telemetry.api.dto.AssignmentResult;
import com.coldchain.modules.telemetry.api.dto.DeviceResult;
import com.coldchain.modules.telemetry.api.dto.ExcursionWindowResult;
import com.coldchain.modules.telemetry.api.dto.IngestBatchCommand;
import com.coldchain.modules.telemetry.api.dto.IngestBatchResult;
import com.coldchain.modules.telemetry.api.dto.RegisterDeviceCommand;
import com.coldchain.modules.telemetry.api.dto.SeriesResult;
import com.coldchain.shared.pagination.PageCriteria;
import com.coldchain.shared.pagination.PagedResult;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

public interface TelemetryApi {

    DeviceResult registerDevice(RegisterDeviceCommand command);

    AssignmentResult assignDevice(AssignDeviceCommand command);

    AssignmentResult openMonitoring(AssignDeviceCommand command);

    void closeMonitoringOf(UUID shipmentId, Instant closedAt);

    AssignmentResult detachDevice(UUID deviceId, Instant detachedAt);

    DeviceResult deviceOf(UUID deviceId);

    DeviceResult deviceOf(UUID deviceId, UUID organizationId);

    IngestBatchResult ingestBatch(IngestBatchCommand command);

    PagedResult<DeviceResult> listDevices(UUID organizationId, PageCriteria criteria);

    SeriesResult seriesOf(UUID shipmentId, UUID organizationId);

    SeriesResult seriesOf(UUID shipmentId);

    ExcursionWindowResult excursionWindowOf(UUID shipmentId, UUID excursionId, Duration margin);
}
