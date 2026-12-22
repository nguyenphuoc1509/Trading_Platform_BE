package com.phuocnt.trading_platform_be.service;

import com.phuocnt.trading_platform_be.entity.User;
import com.phuocnt.trading_platform_be.entity.VerificationCode;
import com.phuocnt.trading_platform_be.enums.VerificationType;

public interface VerificationCodeService {
    /** Replaces any earlier code with a new one. */
    VerificationCode sendVerificationCode(User user, VerificationType verificationType);
    VerificationCode getVerificationCodeById(Long id);
    VerificationCode getVerificationCodeByUserId(Long userId);
    void verifyOtp(VerificationCode verificationCode, String otp);
    void deleteVerificationCode(VerificationCode verificationCode);
}
