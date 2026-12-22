package com.phuocnt.trading_platform_be.service.impl;

import com.phuocnt.trading_platform_be.entity.User;
import com.phuocnt.trading_platform_be.entity.Wallet;
import com.phuocnt.trading_platform_be.entity.WalletTransaction;
import com.phuocnt.trading_platform_be.enums.TransactionStatus;
import com.phuocnt.trading_platform_be.enums.TransactionType;
import com.phuocnt.trading_platform_be.exception.BadRequestException;
import com.phuocnt.trading_platform_be.exception.InsufficientBalanceException;
import com.phuocnt.trading_platform_be.exception.NotFoundException;
import com.phuocnt.trading_platform_be.repository.UserRepository;
import com.phuocnt.trading_platform_be.repository.WalletRepository;
import com.phuocnt.trading_platform_be.repository.WalletTransactionRepository;
import com.phuocnt.trading_platform_be.service.WalletService;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.List;

@Service
@Slf4j
@RequiredArgsConstructor
public class WalletServiceImpl implements WalletService {

    private static final BigDecimal MAX_AMOUNT = new BigDecimal("1000000000");

    private final WalletRepository walletRepository;
    private final WalletTransactionRepository transactionRepository;
    private final UserRepository userRepository;
    private final PlatformTransactionManager transactionManager;

    @Override
    public Wallet getWalletByUserId(Long userId) {
        return walletRepository.findByUserId(userId)
                .orElseGet(() -> {
                    createWallet(userId);
                    return walletRepository.findByUserId(userId)
                            .orElseThrow(() -> new NotFoundException("Wallet not found for userId: " + userId));
                });
    }

    // Own transaction: losing the race to another request must not break the caller's transaction
    private void createWallet(Long userId) {
        TransactionTemplate newTransaction = new TransactionTemplate(transactionManager);
        newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        try {
            newTransaction.executeWithoutResult(status -> {
                Wallet wallet = new Wallet();
                wallet.setUser(userRepository.findById(userId)
                        .orElseThrow(() -> new NotFoundException("User not found")));
                wallet.setBalance(BigDecimal.ZERO);
                walletRepository.saveAndFlush(wallet);
            });
        } catch (DataIntegrityViolationException e) {
            log.debug("[Wallet] Already created by another request for userId {}", userId);
        }
    }

    @Override
    @Transactional
    public Wallet lockWallet(Long userId) {
        return getWalletByUserIdForUpdateOrCreate(userId);
    }

    @Override
    @Transactional
    public Wallet deposit(Long userId, BigDecimal amount) {
        validateUserAmount(amount, "Deposit amount must be positive");
        return credit(userId, amount, TransactionType.DEPOSIT, "Deposit");
    }

    @Override
    @Transactional
    public Wallet withdraw(Long userId, BigDecimal amount) {
        validateUserAmount(amount, "Withdraw amount must be positive");
        return debit(userId, amount, TransactionType.WITHDRAWAL, "Manual withdrawal");
    }

    @Override
    @Transactional
    public Wallet credit(Long userId, BigDecimal amount, TransactionType type, String purpose) {
        validatePositiveAmount(amount, "Amount must be positive");

        Wallet wallet = getWalletByUserIdForUpdateOrCreate(userId);
        wallet.creditAvailable(amount);
        walletRepository.save(wallet);

        saveTransaction(wallet, amount, type, purpose);
        return wallet;
    }

    @Override
    @Transactional
    public Wallet debit(Long userId, BigDecimal amount, TransactionType type, String purpose) {
        validatePositiveAmount(amount, "Amount must be positive");

        Wallet wallet = getWalletByUserIdForUpdateOrCreate(userId);
        try {
            wallet.debitAvailable(amount);
        } catch (IllegalStateException e) {
            throw insufficientAvailable(wallet, amount);
        }
        walletRepository.save(wallet);

        saveTransaction(wallet, amount.negate(), type, purpose);
        return wallet;
    }

    @Override
    @Transactional
    public Wallet lockBalance(Long userId, BigDecimal amount, String purpose) {
        validatePositiveAmount(amount, "Lock amount must be positive");

        Wallet wallet = getWalletByUserIdForUpdateOrCreate(userId);
        try {
            wallet.lock(amount);
        } catch (IllegalStateException e) {
            throw insufficientAvailable(wallet, amount);
        }
        walletRepository.save(wallet);

        saveTransaction(wallet, amount.negate(), TransactionType.BUY, purpose);
        return wallet;
    }

    @Override
    @Transactional
    public Wallet unlockBalance(Long userId, BigDecimal amount, String purpose) {
        validatePositiveAmount(amount, "Unlock amount must be positive");

        Wallet wallet = getWalletByUserIdForUpdateOrCreate(userId);
        try {
            wallet.unlock(amount);
        } catch (IllegalStateException e) {
            throw new InsufficientBalanceException("Insufficient locked balance");
        }
        walletRepository.save(wallet);

        // Reverses the BUY debit recorded by lockBalance, so history adds up to the available balance
        saveTransaction(wallet, amount, TransactionType.BUY, purpose);
        return wallet;
    }

    @Override
    @Transactional
    public Wallet consumeLockedBalance(Long userId, BigDecimal amount) {
        validatePositiveAmount(amount, "Consume locked amount must be positive");

        Wallet wallet = getWalletByUserIdForUpdateOrCreate(userId);
        try {
            wallet.consumeLocked(amount);
        } catch (IllegalStateException e) {
            throw new InsufficientBalanceException("Insufficient locked balance");
        }
        return walletRepository.save(wallet);
    }

    @Override
    public List<WalletTransaction> getTransactionHistory(Long userId) {
        Wallet wallet = getWalletByUserId(userId);
        return transactionRepository.findByWalletOrderByCreatedAtDesc(wallet);
    }

    private Wallet getWalletByUserIdForUpdateOrCreate(Long userId) {
        return walletRepository.findByUserIdForUpdate(userId)
                .orElseGet(() -> {
                    createWallet(userId);
                    return walletRepository.findByUserIdForUpdate(userId)
                            .orElseThrow(() -> new NotFoundException("Wallet not found for userId: " + userId));
                });
    }

    private InsufficientBalanceException insufficientAvailable(Wallet wallet, BigDecimal amount) {
        return new InsufficientBalanceException("Insufficient balance. Need: $" + amount.toPlainString()
                + ", available: $" + wallet.getAvailableBalance().toPlainString());
    }

    // Amounts typed by a user: anything finer than the column scale would be rounded silently
    private void validateUserAmount(BigDecimal amount, String message) {
        validatePositiveAmount(amount, message);
        if (amount.stripTrailingZeros().scale() > Wallet.MONEY_SCALE) {
            throw new BadRequestException("Amount can have at most " + Wallet.MONEY_SCALE + " decimal places");
        }
        if (amount.compareTo(MAX_AMOUNT) > 0) {
            throw new BadRequestException("Amount must not exceed " + MAX_AMOUNT.toPlainString());
        }
    }

    private void validatePositiveAmount(BigDecimal amount, String message) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BadRequestException(message);
        }
    }

    private void saveTransaction(Wallet wallet, BigDecimal amount, TransactionType type, String purpose) {
        WalletTransaction tx = new WalletTransaction();
        tx.setWallet(wallet);
        tx.setAmount(amount);
        tx.setType(type);
        tx.setStatus(TransactionStatus.SUCCESS);
        tx.setPurpose(purpose);
        transactionRepository.save(tx);
    }
}
