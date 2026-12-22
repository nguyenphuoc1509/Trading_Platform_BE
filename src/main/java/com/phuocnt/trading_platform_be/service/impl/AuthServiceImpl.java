package com.phuocnt.trading_platform_be.service.impl;

import com.phuocnt.trading_platform_be.dto.request.RegisterRequest;
import com.phuocnt.trading_platform_be.dto.response.AuthResponse;
import com.phuocnt.trading_platform_be.entity.*;
import com.phuocnt.trading_platform_be.enums.RoleCode;
import com.phuocnt.trading_platform_be.exception.BadRequestException;
import com.phuocnt.trading_platform_be.exception.ConflictException;
import com.phuocnt.trading_platform_be.repository.*;
import com.phuocnt.trading_platform_be.security.JwtService;
import com.phuocnt.trading_platform_be.service.*;
import com.phuocnt.trading_platform_be.utils.OtpUtils;
import jakarta.mail.MessagingException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.Set;
import java.util.stream.Collectors;

@Service
public class AuthServiceImpl implements AuthService {

    @Autowired
    private UserRepository userRepository;
    @Autowired
    private RoleRepository roleRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JwtService jwtService;
    @Autowired
    private TwoFactorOTPService twoFactorOTPService;
    @Autowired
    private EmailService emailService;

    @Override
    public AuthResponse register(RegisterRequest req) {
        if (userRepository.findByEmail(req.getEmail()).isPresent()) {
            throw new ConflictException("Email already exists");
        }

        Role userRole = roleRepository.findByCode(RoleCode.ROLE_USER)
                .orElseThrow(() -> new RuntimeException("Default role not found"));

        User newUser = new User();
        newUser.setEmail(req.getEmail());
        newUser.setFullName(req.getFullName());
        newUser.setPassword(passwordEncoder.encode(req.getPassword()));
        newUser.setRoles(Set.of(userRole));

        User savedUser = userRepository.save(newUser);

        AuthResponse res = new AuthResponse();
        res.setAccessToken(createToken(savedUser));
        res.setStatus(true);
        res.setMessage("Signup successful");
        return res;
    }

    @Override
    public AuthResponse login(String email, String password) throws MessagingException {
        // Same message for both cases, so the reply does not reveal which emails exist
        User user = userRepository.findByEmail(email)
                .filter(found -> passwordEncoder.matches(password, found.getPassword()))
                .orElseThrow(() -> new BadRequestException("Email or password is incorrect"));

        if (user.getTwoFactorAuth() != null && user.getTwoFactorAuth().isEnabled()) {
            String otp = OtpUtils.generateOtp();
            TwoFactorOTP newOtp = twoFactorOTPService.createTwoFactorOTP(user, otp);
            emailService.senVerificationOtpEmail(user.getEmail(), otp);

            AuthResponse res = new AuthResponse();
            res.setMessage("Two factor auth is enabled");
            res.setTwoFactorAuthEnabled(true);
            res.setSession(newOtp.getId());
            return res;
        }

        AuthResponse res = new AuthResponse();
        res.setAccessToken(createToken(user));
        res.setStatus(true);
        res.setMessage("Login successful");
        return res;
    }

    @Override
    public AuthResponse verifyOtp(String id, String otp) {
        TwoFactorOTP twoFactorOTP = twoFactorOTPService.findById(id);

        if (twoFactorOTP == null) {
            throw new BadRequestException("Invalid session");
        }

        twoFactorOTPService.verifyTwoFactorOTP(twoFactorOTP, otp);
        twoFactorOTPService.deleteTwoFactorOTP(twoFactorOTP);

        AuthResponse res = new AuthResponse();
        res.setAccessToken(createToken(twoFactorOTP.getUser()));
        res.setStatus(true);
        res.setMessage("Two factor auth verified successfully");
        res.setTwoFactorAuthEnabled(true);
        return res;
    }

    private String createToken(User user) {
        String roles = user.getRoles().stream()
                .map(role -> role.getCode().name())
                .collect(Collectors.joining(","));
        return jwtService.generateToken(user.getEmail(), roles);
    }
}
