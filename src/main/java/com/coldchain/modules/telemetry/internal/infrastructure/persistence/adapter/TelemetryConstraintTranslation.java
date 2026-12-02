package com.coldchain.modules.telemetry.internal.infrastructure.persistence.adapter;

import com.coldchain.modules.telemetry.internal.exception.TelemetryErrorCode;
import com.coldchain.shared.exception.CoreErrorCode;
import com.coldchain.shared.exception.DomainException;
import com.coldchain.shared.exception.ErrorCode;
import java.util.Locale;
import java.util.Map;
import org.springframework.dao.DataIntegrityViolationException;

final class TelemetryConstraintTranslation {

    private static final Map<String, ErrorCode> BY_CONSTRAINT = Map.of(
            "UX_DEVICE_ASSIGNMENT_ACTIVE", TelemetryErrorCode.DEVICE_ALREADY_ASSIGNED,
            "UX_DEVICE_SERIAL_LIVE", TelemetryErrorCode.SERIAL_ALREADY_REGISTERED,
            "UQ_READING_BATCH_IDEMPOTENCY", CoreErrorCode.CONCURRENT_MODIFICATION);

    private TelemetryConstraintTranslation() {
    }

    static RuntimeException translate(DataIntegrityViolationException cause) {
        String message = cause.getMostSpecificCause().getMessage().toUpperCase(Locale.ROOT);
        return BY_CONSTRAINT.entrySet().stream()
                .filter(entry -> message.contains(entry.getKey()))
                .findFirst()
                .<RuntimeException>map(entry -> DomainException.of(entry.getValue()))
                .orElse(cause);
    }
}
