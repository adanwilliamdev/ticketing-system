package com.ticketing.security;

import com.ticketing.exception.ErrorCode;
import com.ticketing.domain.Account;
import com.ticketing.exception.BusinessException;
import com.ticketing.repository.AccountRepository;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class AccountService implements UserDetailsService {

    private final AccountRepository accounts;
    private final PasswordEncoder encoder;

    public AccountService(AccountRepository accounts, PasswordEncoder encoder) {
        this.accounts = accounts;
        this.encoder = encoder;
    }

    public void register(String email, String password) {
        // BCrypt considera no máximo 72 bytes.
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new BusinessException(ErrorCode.PASSWORD_TOO_LONG);
        }
        try {
            accounts.saveAndFlush(new Account(normalize(email), encoder.encode(password)));
        } catch (DataIntegrityViolationException error) {
            throw new BusinessException(ErrorCode.EMAIL_ALREADY_REGISTERED);
        }
    }

    @Override
    public UserDetails loadUserByUsername(String email) {
        return accounts.findByEmail(normalize(email))
                .map(a -> new AccountPrincipal(a.getId(), a.getEmail(), a.getPasswordHash(), a.getRole()))
                .orElseThrow(() -> new UsernameNotFoundException("Unknown account"));
    }

    private static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
