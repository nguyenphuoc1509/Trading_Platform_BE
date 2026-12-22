package com.phuocnt.trading_platform_be.repository;

import com.phuocnt.trading_platform_be.entity.ForgotPassword;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;


public interface ForgotPasswordRepository extends JpaRepository<ForgotPassword, String> {
    ForgotPassword findByUserId(Long userId);

    // One atomic statement, so parallel guesses cannot get past the limit. Returns 0 when exhausted.
    @Modifying
    @Transactional
    @Query("update ForgotPassword t set t.attempts = coalesce(t.attempts, 0) + 1 "
            + "where t.id = :id and coalesce(t.attempts, 0) < :max")
    int useAttempt(@Param("id") String id, @Param("max") int max);
}
