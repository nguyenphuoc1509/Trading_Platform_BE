package com.phuocnt.trading_platform_be.service;

import com.phuocnt.trading_platform_be.entity.Wallet;
import com.phuocnt.trading_platform_be.entity.WalletTransaction;

import com.phuocnt.trading_platform_be.enums.TransactionType;

import java.math.BigDecimal;
import java.util.List;

public interface WalletService {
    Wallet getWalletByUserId(Long userId);
    Wallet deposit(Long userId, BigDecimal amount);
    Wallet withdraw(Long userId, BigDecimal amount);
    Wallet lockBalance(Long userId, BigDecimal amount, String purpose);
    Wallet unlockBalance(Long userId, BigDecimal amount, String purpose);
    /** Spends locked funds. Not recorded again: the BUY was recorded when the funds were locked. */
    Wallet consumeLockedBalance(Long userId, BigDecimal amount);
    Wallet credit(Long userId, BigDecimal amount, TransactionType type, String purpose);
    Wallet debit(Long userId, BigDecimal amount, TransactionType type, String purpose);
    /** Locks the user's wallet row until the current transaction ends, creating it if needed. */
    Wallet lockWallet(Long userId);
    List<WalletTransaction> getTransactionHistory(Long userId);
}
