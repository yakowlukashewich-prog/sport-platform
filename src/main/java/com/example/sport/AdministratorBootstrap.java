package com.example.sport;

import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Component
class AdministratorBootstrap implements ApplicationRunner {
    private final AccountRepository accounts;
    private final PasswordEncoder passwords;
    private final String email;
    private final String password;

    AdministratorBootstrap(AccountRepository accounts, PasswordEncoder passwords,
                           @Value("${SPORT_ADMIN_EMAIL:}") String email,
                           @Value("${SPORT_ADMIN_PASSWORD:}") String password) {
        this.accounts = accounts;
        this.passwords = passwords;
        this.email = SecurityConfiguration.normalizeEmail(email);
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (email.isEmpty() && password.isEmpty()) {
            return;
        }
        if (email.isBlank() || email.length() > 254 || !email.contains("@")
                || password.isBlank() || password.length() < 12
                || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalStateException("Укажите почту администратора и пароль от 12 символов до 72 байт.");
        }
        Account existing = accounts.findByEmail(email).orElse(null);
        if (existing == null) {
            accounts.saveAndFlush(new Account("Администратор", email, passwords.encode(password), "ADMIN"));
        } else if (!"ADMIN".equals(existing.role())) {
            throw new IllegalStateException("Почта администратора уже занята. Укажите другую почту.");
        }
    }
}
