package com.phuocnt.trading_platform_be.controller;

import com.phuocnt.trading_platform_be.dto.request.ForgotPasswordTokenRequest;
import com.phuocnt.trading_platform_be.dto.request.LoginRequest;
import com.phuocnt.trading_platform_be.dto.request.RegisterRequest;
import com.phuocnt.trading_platform_be.exception.BadRequestException;
import jakarta.validation.Valid;
import com.phuocnt.trading_platform_be.dto.request.ResetPasswordRequest;
import com.phuocnt.trading_platform_be.dto.response.ApiResponse;
import com.phuocnt.trading_platform_be.dto.response.AuthResponse;
import com.phuocnt.trading_platform_be.entity.ForgotPassword;
import com.phuocnt.trading_platform_be.entity.User;
import com.phuocnt.trading_platform_be.enums.VerificationType;
import com.phuocnt.trading_platform_be.service.AuthService;
import com.phuocnt.trading_platform_be.service.EmailService;
import com.phuocnt.trading_platform_be.service.ForgotPasswordService;
import com.phuocnt.trading_platform_be.service.UserService;
import jakarta.mail.MessagingException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;


@RestController
@RequestMapping("/auth")
public class AuthController {

    @Autowired
    private AuthService authService;

    @Autowired
    private UserService userService;

    @Autowired
    private ForgotPasswordService forgotPasswordService;

    @Autowired
    private EmailService emailService;

    @PostMapping("/signup")
    public ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest req) {
        return new ResponseEntity<>(authService.register(req), HttpStatus.CREATED);
    }

    @PostMapping("/signin")
    public ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest loginRequest) throws MessagingException {
        return ResponseEntity.ok(authService.login(loginRequest.getEmail(), loginRequest.getPassword()));
    }

    @PostMapping("/two-factor/otp/{otp}")
    public ResponseEntity<AuthResponse> verifyOtp(@PathVariable String otp, @RequestParam String id) {
        return ResponseEntity.ok(authService.verifyOtp(id, otp));
    }

    @PostMapping("/reset-password/send-otp")
    public ResponseEntity<AuthResponse> sendPasswordOtp(@Valid @RequestBody ForgotPasswordTokenRequest req)
            throws MessagingException {
        if (req.getVerificationType() != VerificationType.EMAIL) {
            throw new BadRequestException("Only EMAIL verification is supported");
        }
        User user = userService.findByEmail(req.getSendTo());
        ForgotPassword forgotPassword = forgotPasswordService.createToken(user, req.getVerificationType());
        emailService.senVerificationOtpEmail(user.getEmail(), forgotPassword.getOtp());

        AuthResponse res = new AuthResponse();
        res.setSession(forgotPassword.getId());
        res.setMessage("Otp reset password sent successfully");

        return new ResponseEntity<>(res, HttpStatus.OK);
    }

    @PostMapping("/reset-password/verify-otp")
    public ResponseEntity<ApiResponse> verifyPasswordOtp(
            @RequestParam String id,
            @Valid @RequestBody ResetPasswordRequest req) {

        ForgotPassword forgotPassword = forgotPasswordService.findById(id);

        if (forgotPassword == null) {
            throw new BadRequestException("Invalid reset password session");
        }

        forgotPasswordService.verifyOtp(forgotPassword, req.getOtp());
        userService.updatePassword(forgotPassword.getUser(), req.getPassword());
        forgotPasswordService.deleteToken(forgotPassword);

        ApiResponse res = new ApiResponse();
        res.setMessage("Password updated successfully");
        res.setStatus(true);
        return new ResponseEntity<>(res, HttpStatus.CREATED);
    }
}
