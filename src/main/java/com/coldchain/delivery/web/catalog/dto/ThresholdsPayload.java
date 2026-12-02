package com.coldchain.delivery.web.catalog.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;

public record ThresholdsPayload(
        @NotNull @DecimalMin("-90.00") @DecimalMax("90.00") @Digits(integer = 3, fraction = 2)
        BigDecimal minCelsius,
        @NotNull @DecimalMin("-90.00") @DecimalMax("90.00") @Digits(integer = 3, fraction = 2)
        BigDecimal maxCelsius,
        @PositiveOrZero @Max(999_999) int maxSingleExcursionMinutes,
        @PositiveOrZero @Max(999_999) int maxCumulativeExcursionMinutes,
        @NotNull @DecimalMin("0.00") @DecimalMax("100.00") @Digits(integer = 3, fraction = 2)
        BigDecimal minCoveragePercent) {
}
