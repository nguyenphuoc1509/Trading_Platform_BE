package com.phuocnt.trading_platform_be.service.impl;

import com.phuocnt.trading_platform_be.entity.ForgotPassword;
import com.phuocnt.trading_platform_be.entity.User;
import com.phuocnt.trading_platform_be.enums.VerificationType;
import com.phuocnt.trading_platform_be.repository.ForgotPasswordRepository;
import com.phuocnt.trading_platform_be.exception.TooManyRequestsException;
import com.phuocnt.trading_platform_be.service.ForgotPasswordService;
import com.phuocnt.trading_platform_be.service.OtpGuard;
import com.phuocnt.trading_platform_be.utils.OtpUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

@Service
public class ForgotPasswordImpl implements ForgotPasswordService {

    private static final int RESEND_COOLDOWN_SECONDS = 60;

    @Autowired
    private ForgotPasswordRepository forgotPasswordRepository;

    @Override
    public ForgotPassword createToken(User user, VerificationType verificationType) {
        int attempts = 0;
        ForgotPassword oldToken = forgotPasswordRepository.findByUserId(user.getId());
        if (oldToken != null) {
            attempts = OtpGuard.attemptsToCarryOver(oldToken.getAttempts(), oldToken.getExpiredAt());

            LocalDateTime sentAt = oldToken.getExpiredAt().minusMinutes(OtpUtils.OTP_VALID_MINUTES);
            if (sentAt.plusSeconds(RESEND_COOLDOWN_SECONDS).isAfter(LocalDateTime.now())) {
                throw new TooManyRequestsException("Please wait a minute before requesting another code.");
            }
            forgotPasswordRepository.delete(oldToken);
        }

        ForgotPassword token = new ForgotPassword();
        token.setId(UUID.randomUUID().toString());
        token.setUser(user);
        token.setOtp(OtpUtils.generateOtp());
        token.setVerificationType(verificationType);
        token.setSendTo(user.getEmail());
        token.setExpiredAt(OtpUtils.generateExpiredAt());
        token.setAttempts(attempts);
        return forgotPasswordRepository.save(token);
    }

    @Override
    public void verifyOtp(ForgotPassword forgotPassword, String otp) {
        OtpGuard.verify(forgotPassword.getOtp(), otp, forgotPassword.getExpiredAt(),
                max -> forgotPasswordRepository.useAttempt(forgotPassword.getId(), max));
    }

    @Override
    public ForgotPassword findById(String id) {
        Optional<ForgotPassword> forgotPassword = forgotPasswordRepository.findById(id);
        return forgotPassword.orElse(null);
    }

    @Override
    public void deleteToken(ForgotPassword forgotPassword) {
        forgotPasswordRepository.delete(forgotPassword);
    }
}
