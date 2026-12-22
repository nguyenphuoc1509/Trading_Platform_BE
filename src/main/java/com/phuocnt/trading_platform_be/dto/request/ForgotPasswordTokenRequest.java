package com.phuocnt.trading_platform_be.dto.request;

import com.phuocnt.trading_platform_be.enums.VerificationType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class ForgotPasswordTokenRequest {
    @NotBlank(message = "is required")
    private String sendTo;

    @NotNull(message = "is required")
    private VerificationType verificationType;
}
