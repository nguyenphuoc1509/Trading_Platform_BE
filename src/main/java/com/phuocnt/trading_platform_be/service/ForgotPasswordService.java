package com.phuocnt.trading_platform_be.service;

import com.phuocnt.trading_platform_be.entity.ForgotPassword;
import com.phuocnt.trading_platform_be.entity.User;
import com.phuocnt.trading_platform_be.enums.VerificationType;

import java.util.Optional;

public interface ForgotPasswordService {
    /** Replaces any earlier code with a new one. */
    ForgotPassword createToken(User user, VerificationType verificationType);
    void verifyOtp(ForgotPassword forgotPassword, String otp);
    ForgotPassword findById(String id);
    void deleteToken(ForgotPassword forgotPassword);
}
