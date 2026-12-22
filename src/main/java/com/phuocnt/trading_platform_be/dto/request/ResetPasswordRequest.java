package com.phuocnt.trading_platform_be.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class ResetPasswordRequest {
    @NotBlank(message = "is required")
    private String otp;

    @NotBlank(message = "is required")
    @Size(min = 6, max = 72, message = "must be 6 to 72 characters")
    private String password;
}
