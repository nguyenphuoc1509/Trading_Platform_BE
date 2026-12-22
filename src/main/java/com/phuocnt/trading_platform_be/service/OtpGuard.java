package com.phuocnt.trading_platform_be.service;

import com.phuocnt.trading_platform_be.exception.BadRequestException;
import com.phuocnt.trading_platform_be.exception.TooManyRequestsException;

import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.function.IntUnaryOperator;

/**
 * Brute-force rules shared by every OTP. The attempt count survives asking for a new code;
 * otherwise an attacker could reset it by requesting codes in a loop.
 */
public final class OtpGuard {

    public static final int MAX_ATTEMPTS = 5;
    private static final Duration LOCKOUT = Duration.ofMinutes(10);

    private OtpGuard() {
    }

    /** Attempts a replacement code starts with. Throws while the previous code is locked out. */
    public static int attemptsToCarryOver(Integer previousAttempts, LocalDateTime previousExpiredAt) {
        if (previousExpiredAt.plus(LOCKOUT).isBefore(LocalDateTime.now())) return 0;

        int attempts = previousAttempts == null ? 0 : previousAttempts;
        if (attempts >= MAX_ATTEMPTS) {
            throw new TooManyRequestsException("Too many wrong codes. Please try again in 15 minutes.");
        }
        return attempts;
    }

    /**
     * @param useAttempt counts one attempt given the maximum; returns 0 if none are left
     */
    public static void verify(String expected, String actual, LocalDateTime expiredAt, IntUnaryOperator useAttempt) {
        if (expiredAt.isBefore(LocalDateTime.now())) {
            throw new BadRequestException("OTP has expired. Please request a new one.");
        }
        if (useAttempt.applyAsInt(MAX_ATTEMPTS) == 0) {
            throw new TooManyRequestsException("Too many wrong codes. Please try again in 15 minutes.");
        }
        if (actual == null || !MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8), actual.getBytes(StandardCharsets.UTF_8))) {
            throw new BadRequestException("Wrong OTP");
        }
    }
}
