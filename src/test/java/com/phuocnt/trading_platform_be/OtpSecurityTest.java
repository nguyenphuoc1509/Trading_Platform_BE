package com.phuocnt.trading_platform_be;

import com.icegreen.greenmail.configuration.GreenMailConfiguration;
import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.util.ServerSetupTest;
import com.phuocnt.trading_platform_be.entity.ForgotPassword;
import com.phuocnt.trading_platform_be.entity.TwoFactorOTP;
import com.phuocnt.trading_platform_be.entity.User;
import com.phuocnt.trading_platform_be.entity.VerificationCode;
import com.phuocnt.trading_platform_be.repository.ForgotPasswordRepository;
import com.phuocnt.trading_platform_be.repository.TwoFactorOTPRepository;
import com.phuocnt.trading_platform_be.repository.UserRepository;
import com.phuocnt.trading_platform_be.repository.VerificationCodeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
class OtpSecurityTest {

    @RegisterExtension
    static GreenMailExtension greenMail = new GreenMailExtension(ServerSetupTest.SMTP)
            .withConfiguration(GreenMailConfiguration.aConfig().withUser("test", "test"))
            .withPerMethodLifecycle(false);

    private static final String PASSWORD = "123456";

    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private UserRepository userRepository;
    @Autowired private ForgotPasswordRepository forgotPasswordRepository;
    @Autowired private TwoFactorOTPRepository twoFactorOTPRepository;
    @Autowired private VerificationCodeRepository verificationCodeRepository;

    private MockMvc mockMvc;
    private String email;
    private String token;

    @BeforeEach
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity()).build();
        email = UUID.randomUUID() + "@test.com";
        token = read(postJson("/auth/signup", Map.of("fullName", "T", "email", email, "password", PASSWORD))
                .andExpect(status().isCreated()), "accessToken");
    }

    @Test
    void resetPassword_locksAfterFiveWrongCodes_evenForTheRightOne() throws Exception {
        String session = read(sendReset().andExpect(status().isOk()), "session");
        ForgotPassword saved = forgotPasswordRepository.findById(session).orElseThrow();

        for (int i = 0; i < 5; i++) verifyReset(session, wrong(saved.getOtp())).andExpect(status().isBadRequest());
        verifyReset(session, saved.getOtp()).andExpect(status().isTooManyRequests());

        // Asking for a new code must not reset the counter
        saved = forgotPasswordRepository.findById(session).orElseThrow();
        saved.setExpiredAt(LocalDateTime.now().minusMinutes(1));
        forgotPasswordRepository.save(saved);
        sendReset().andExpect(status().isTooManyRequests());
    }

    @Test
    void resetPassword_parallelGuesses_cannotPassTheLimit() throws Exception {
        String session = read(sendReset(), "session");
        String wrong = wrong(forgotPasswordRepository.findById(session).orElseThrow().getOtp());

        long compared = IntStream.range(0, 40).parallel().mapToObj(i -> {
            try {
                return verifyReset(session, wrong).andReturn().getResponse().getStatus();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }).filter(status -> status == 400).count();
        assertThat(compared).isEqualTo(5);
    }

    @Test
    void resetPassword_withTheRightCode_changesThePassword() throws Exception {
        String session = read(sendReset(), "session");
        sendReset().andExpect(status().isTooManyRequests()); // resend cooldown
        String otp = forgotPasswordRepository.findById(session).orElseThrow().getOtp();

        verifyReset(session, otp).andExpect(status().isCreated());
        login(PASSWORD).andExpect(status().isBadRequest());
        login("newpassword").andExpect(status().isOk());
        verifyReset(session, otp).andExpect(status().isBadRequest()); // single use
    }

    @Test
    void twoFactor_expiredCodeIsReplaced_andLoginThenNeedsTheOtp() throws Exception {
        sendVerification().andExpect(status().isOk());
        User user = userRepository.findByEmail(email).orElseThrow();
        VerificationCode old = verificationCodeRepository.findByUserId(user.getId());
        old.setExpiredAt(LocalDateTime.now().minusMinutes(1));
        verificationCodeRepository.save(old);

        sendVerification().andExpect(status().isOk());
        VerificationCode fresh = verificationCodeRepository.findByUserId(user.getId());
        assertThat(fresh.getExpiredAt()).isAfter(LocalDateTime.now());
        mockMvc.perform(patch("/user/enable-two-factor/verify-otp/" + fresh.getOtp())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.twoFactorEnabled").value(true));

        // The frontend relies on this exact field name
        String session = read(login(PASSWORD).andExpect(status().isOk())
                .andExpect(jsonPath("$.twoFactorAuthEnabled").value(true))
                .andExpect(jsonPath("$.accessToken").isEmpty()), "session");
        TwoFactorOTP otp = twoFactorOTPRepository.findById(session).orElseThrow();

        verifyTwoFactor(session, wrong(otp.getOtp())).andExpect(status().isBadRequest());
        verifyTwoFactor(session, otp.getOtp()).andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty());
    }

    @Test
    void twoFactor_loggingInAgain_doesNotResetTheAttempts() throws Exception {
        User user = userRepository.findByEmail(email).orElseThrow();
        user.getTwoFactorAuth().setEnabled(true);
        userRepository.save(user);

        for (int i = 0; i < 5; i++) {
            String session = read(login(PASSWORD).andExpect(status().isOk()), "session");
            String otp = twoFactorOTPRepository.findById(session).orElseThrow().getOtp();
            verifyTwoFactor(session, wrong(otp)).andExpect(status().isBadRequest());
        }
        login(PASSWORD).andExpect(status().isTooManyRequests());
    }

    @Test
    void signup_rejectsInvalidInput() throws Exception {
        postJson("/auth/signup", Map.of("fullName", "T", "email", "not-an-email", "password", PASSWORD))
                .andExpect(status().isBadRequest());
        postJson("/auth/signup", Map.of("fullName", "T", "email", "ok@test.com", "password", "123"))
                .andExpect(status().isBadRequest());
    }

    private ResultActions sendReset() throws Exception {
        return postJson("/auth/reset-password/send-otp", Map.of("sendTo", email, "verificationType", "EMAIL"));
    }

    private ResultActions verifyReset(String session, String otp) throws Exception {
        return postJson("/auth/reset-password/verify-otp?id=" + session,
                Map.of("otp", otp, "password", "newpassword"));
    }

    private ResultActions login(String password) throws Exception {
        return postJson("/auth/signin", Map.of("email", email, "password", password));
    }

    private ResultActions verifyTwoFactor(String session, String otp) throws Exception {
        return mockMvc.perform(post("/auth/two-factor/otp/" + otp).param("id", session));
    }

    private ResultActions sendVerification() throws Exception {
        return mockMvc.perform(post("/user/verification/EMAIL/send-otp").header("Authorization", "Bearer " + token));
    }

    private ResultActions postJson(String url, Object body) throws Exception {
        return mockMvc.perform(post(url).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)));
    }

    private String read(ResultActions result, String field) throws Exception {
        return objectMapper.readTree(result.andReturn().getResponse().getContentAsString()).get(field).asText();
    }

    private String wrong(String otp) {
        return otp.equals("000000") ? "111111" : "000000";
    }
}
