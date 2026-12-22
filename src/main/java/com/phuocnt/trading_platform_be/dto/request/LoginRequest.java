package com.phuocnt.trading_platform_be.dto.request;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class LoginRequest {
    @NotBlank(message = "is required")
    private String email;

    @NotBlank(message = "is required")
    private String password;
}
