package com.phuocnt.trading_platform_be.dto.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class RegisterRequest {
    @NotBlank(message = "is required")
    @Size(max = 255, message = "is too long")
    private String fullName;

    @NotBlank(message = "is required")
    @Email(message = "is not a valid email address")
    @Size(max = 255, message = "is too long")
    private String email;

    // BCrypt only accepts up to 72 bytes
    @NotBlank(message = "is required")
    @Size(min = 6, max = 72, message = "must be 6 to 72 characters")
    private String password;
}
