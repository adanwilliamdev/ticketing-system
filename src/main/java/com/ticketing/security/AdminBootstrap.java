package com.ticketing.security;

import com.ticketing.domain.Account;
import com.ticketing.repository.AccountRepository;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Cria o administrador a partir de ADMIN_EMAIL e ADMIN_PASSWORD. Nunca promove uma conta já existente: como o
 * cadastro não confirma e-mail, outra pessoa poderia ter registrado o endereço antes.
 */
@Component
public class AdminBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrap.class);

    private final AccountRepository accounts;
    private final PasswordEncoder encoder;
    private final String email;
    private final String password;

    public AdminBootstrap(AccountRepository accounts, PasswordEncoder encoder,
                          @Value("${ticketing.admin.email:}") String email,
                          @Value("${ticketing.admin.password:}") String password) {
        this.accounts = accounts;
        this.encoder = encoder;
        this.email = email.trim().toLowerCase(Locale.ROOT);
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (email.isEmpty() || password.isEmpty()) {
            return;
        }
        accounts.findByEmail(email).ifPresentOrElse(account -> {
            if (!"ADMIN".equals(account.getRole())) {
                log.warn("ADMIN_EMAIL belongs to a regular account; it was NOT promoted");
            }
        }, () -> {
            if (password.length() < 12 || password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72) {
                log.error("ADMIN_PASSWORD must have 12 to 72 characters; admin not created");
                return;
            }
            accounts.save(Account.admin(email, encoder.encode(password)));
            log.info("Admin account created");
        });
    }
}
