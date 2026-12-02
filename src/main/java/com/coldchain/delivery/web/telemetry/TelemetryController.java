package com.coldchain.delivery.web.telemetry;

import com.coldchain.delivery.web.telemetry.dto.AssignDeviceRequest;
import com.coldchain.delivery.web.telemetry.dto.AssignmentResponse;
import com.coldchain.delivery.web.telemetry.dto.DeviceResponse;
import com.coldchain.delivery.web.telemetry.dto.IngestBatchRequest;
import com.coldchain.delivery.web.telemetry.dto.IngestBatchResponse;
import com.coldchain.delivery.web.telemetry.dto.RegisterDeviceRequest;
import com.coldchain.delivery.web.telemetry.mapper.TelemetryWebMapper;
import com.coldchain.modules.shipment.api.ShipmentApi;
import com.coldchain.modules.telemetry.api.TelemetryApi;
import com.coldchain.modules.telemetry.api.dto.SeriesResult;
import com.coldchain.shared.pagination.SortCatalog;
import com.coldchain.shared.response.ApiResponse;
import com.coldchain.shared.response.ApiResponseFactory;
import com.coldchain.shared.security.CurrentActor;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "Telemetry", description = "Devices, the batches they send and the series they build")
@RequestMapping("/v1")
public class TelemetryController {

    private static final SortCatalog<DeviceSortField> SORTABLE =
            SortCatalog.of(DeviceSortField.class, DeviceSortField.SERIAL_NUMBER, Sort.Direction.ASC);

    private static final String DEPRECATED_SINCE = "@1796083200";

    private static final String SUNSET = "Tue, 01 Jun 2027 00:00:00 GMT";

    private final TelemetryApi telemetry;

    private final ShipmentApi shipments;

    private final TelemetryWebMapper mapper;

    private final ApiResponseFactory responses;

    private final CurrentActor currentActor;

    private final Clock clock;

    public TelemetryController(TelemetryApi telemetry, ShipmentApi shipments, TelemetryWebMapper mapper,
            ApiResponseFactory responses, CurrentActor currentActor, Clock clock) {
        this.telemetry = telemetry;
        this.shipments = shipments;
        this.mapper = mapper;
        this.responses = responses;
        this.currentActor = currentActor;
        this.clock = clock;
    }

    @PostMapping("/devices")
    @Operation(summary = "Register a sensor device",
            description = "The declared sampling interval is what later says how many readings were "
                    + "expected, which is how coverage is judged.")
    @PreAuthorize("hasAuthority('SCOPE_DEVICE_WRITE')")
    public ResponseEntity<ApiResponse<DeviceResponse>> register(
            @Valid @RequestBody RegisterDeviceRequest request) {
        return responses.respond(TelemetrySuccessCode.DEVICE_REGISTERED,
                mapper.toResponse(telemetry.registerDevice(
                        mapper.toCommand(currentActor.requireOrganizationId(), request))));
    }

    @GetMapping("/devices")
    @Operation(summary = "List the devices of the organization")
    @PreAuthorize("hasAuthority('SCOPE_DEVICE_READ')")
    public ResponseEntity<ApiResponse<List<DeviceResponse>>> list(Pageable pageable) {
        return responses.paginated(TelemetrySuccessCode.DEVICE_LISTED,
                telemetry.listDevices(currentActor.requireOrganizationId(), SORTABLE.apply(pageable))
                        .map(mapper::toResponse));
    }

    @Deprecated
    @PostMapping("/devices/{deviceId}/assignment")
    @Operation(summary = "Confirm the window a dispatch opened for a device",
            deprecated = true,
            description = "Dispatching a shipment with a device is what attaches it, with the thresholds "
                    + "the shipment froze and the moment it left. This endpoint no longer opens a "
                    + "window: it answers the one the dispatch opened, ignores the thresholds and the "
                    + "time in the body, and refuses a device that no dispatch attached to that "
                    + "shipment. It answers with a Deprecation header and goes away at its Sunset.")
    @PreAuthorize("hasAuthority('SCOPE_DEVICE_WRITE')")
    public ResponseEntity<ApiResponse<AssignmentResponse>> assign(@PathVariable UUID deviceId,
            @Valid @RequestBody AssignDeviceRequest request, HttpServletResponse response) {
        announceDeprecationAndSunset(response);
        return responses.respond(TelemetrySuccessCode.DEVICE_ASSIGNED,
                mapper.toResponse(telemetry.assignDevice(mapper.toCommand(deviceId, request))));
    }

    private static void announceDeprecationAndSunset(HttpServletResponse response) {
        response.setHeader("Deprecation", DEPRECATED_SINCE);
        response.setHeader("Sunset", SUNSET);
    }

    @DeleteMapping("/devices/{deviceId}/assignment")
    @Operation(summary = "Detach a device",
            description = "Closes the window, it does not delete it. Only the organization that owns "
                    + "the device can detach it; delivering or rejecting the shipment closes it too.")
    @PreAuthorize("hasAuthority('SCOPE_DEVICE_WRITE')")
    public ResponseEntity<ApiResponse<AssignmentResponse>> detach(@PathVariable UUID deviceId) {
        return responses.respond(TelemetrySuccessCode.DEVICE_DETACHED,
                mapper.toResponse(telemetry.detachDevice(deviceId, clock.instant())));
    }

    @PostMapping("/telemetry/batches")
    @Operation(summary = "Send a batch of readings",
            description = "Idempotent by key: the same batch sent again writes nothing and answers "
                    + "REPLAYED. Readings outside every assignment window, duplicates and impossible "
                    + "values are discarded with a reason, and the rest still go in.")
    @PreAuthorize("hasAuthority('SCOPE_TELEMETRY_INGEST')")
    public ResponseEntity<ApiResponse<IngestBatchResponse>> ingest(
            @Valid @RequestBody IngestBatchRequest request) {
        return responses.respond(TelemetrySuccessCode.BATCH_INGESTED,
                mapper.toResponse(telemetry.ingestBatch(
                        mapper.toCommand(currentActor.requireOrganizationId(), request))));
    }

    @GetMapping("/shipments/{shipmentId}/series")
    @Operation(summary = "The temperature series of a shipment and its excursions",
            description = "Every organization taking part in the shipment sees the same series, "
                    + "whoever's gateway sent it. One that takes no part gets a 404.")
    @PreAuthorize("hasAuthority('SCOPE_TELEMETRY_READ')")
    public ResponseEntity<ApiResponse<SeriesResult>> series(@PathVariable UUID shipmentId) {
        UUID visible = shipments.shipmentOf(shipmentId, currentActor.requireOrganizationId()).id();
        return responses.respond(TelemetrySuccessCode.SERIES_RETRIEVED, telemetry.seriesOf(visible));
    }
}
