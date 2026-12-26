package com.ticketing.security;

import com.ticketing.exception.ErrorCode;
import com.ticketing.config.LimitProperties;
import com.ticketing.exception.TooManyRequestsException;
import org.springframework.stereotype.Service;

/** Cadastro com limite por IP, para que o limite por usuário não seja contornado criando contas. */
@Service
public class RegistrationService {

    private final AccountService accounts;
    private final RateLimiter limiter;
    private final LimitProperties limits;

    public RegistrationService(AccountService accounts, RateLimiter limiter, LimitProperties limits) {
        this.accounts = accounts;
        this.limiter = limiter;
        this.limits = limits;
    }

    public void register(String email, String password, String clientIp) {
        if (!limiter.tryAcquire("register:" + clientIp, limits.registrationsPerHour(), 3600)) {
            throw new TooManyRequestsException(ErrorCode.TOO_MANY_REGISTRATIONS);
        }
        accounts.register(email, password);
    }
}
