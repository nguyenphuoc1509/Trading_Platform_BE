package com.phuocnt.trading_platform_be.service.impl;

import com.phuocnt.trading_platform_be.entity.User;
import com.phuocnt.trading_platform_be.entity.VerificationCode;
import com.phuocnt.trading_platform_be.enums.VerificationType;
import com.phuocnt.trading_platform_be.repository.VerificationCodeRepository;
import com.phuocnt.trading_platform_be.exception.NotFoundException;
import com.phuocnt.trading_platform_be.service.OtpGuard;
import com.phuocnt.trading_platform_be.service.VerificationCodeService;
import com.phuocnt.trading_platform_be.utils.OtpUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Optional;

@Service
public class VerificationCodeServiceImpl implements VerificationCodeService {

    @Autowired
    private VerificationCodeRepository verificationCodeRepository;

    @Override
    public VerificationCode sendVerificationCode(User user, VerificationType verificationType) {
        int attempts = 0;
        VerificationCode oldCode = verificationCodeRepository.findByUserId(user.getId());
        if (oldCode != null) {
            attempts = OtpGuard.attemptsToCarryOver(oldCode.getAttempts(), oldCode.getExpiredAt());
            verificationCodeRepository.delete(oldCode);
        }

        VerificationCode verificationCode1 = new VerificationCode();
        verificationCode1.setEmail(user.getEmail());
        verificationCode1.setAttempts(attempts);
        verificationCode1.setOtp(OtpUtils.generateOtp());
        verificationCode1.setVerificationType(verificationType);
        verificationCode1.setUser(user);
        verificationCode1.setExpiredAt(OtpUtils.generateExpiredAt());
        return verificationCodeRepository.save(verificationCode1);
    }

    @Override
    public VerificationCode getVerificationCodeById(Long id) {
        Optional<VerificationCode> verificationCode = verificationCodeRepository.findById(id);
        if (verificationCode.isPresent()) {
            return verificationCode.get();
        }
        throw new NotFoundException("Verification code not found");
    }

    @Override
    public VerificationCode getVerificationCodeByUserId(Long userId) {
        return verificationCodeRepository.findByUserId(userId);
    }

    @Override
    public void verifyOtp(VerificationCode verificationCode, String otp) {
        OtpGuard.verify(verificationCode.getOtp(), otp, verificationCode.getExpiredAt(),
                max -> verificationCodeRepository.useAttempt(verificationCode.getId(), max));
    }

    @Override
    public void deleteVerificationCode(VerificationCode verificationCode) {
        verificationCodeRepository.delete(verificationCode);
    }
}
