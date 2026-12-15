package com.ridehailing.location.dto;

import jakarta.validation.constraints.*;

public record DriverLocationRequest(@NotNull @Positive Long driverId,
        @NotNull @Min(-90) @Max(90) Long latitude, @NotNull @Min(-180) @Max(180) Long longitude) {}
