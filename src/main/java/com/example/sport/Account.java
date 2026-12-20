package com.example.sport;

import jakarta.persistence.*;

@Entity
@Table(name = "accounts")
class Account {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "telegram_id", updatable = false)
    private Long telegramId;

    Long telegramId() { return telegramId; }

    @Column(name = "full_name", nullable = false, length = 150)
    private String fullName;

    @Column(nullable = false, unique = true, length = 254)
    private String email;

    @Column(name = "password_hash", nullable = false, length = 100)
    private String passwordHash;

    @Column(nullable = false, length = 24)
    private String role;

    @Version
    @Column(nullable = false)
    private long version;

    protected Account() {
    }

    Account(String fullName, String email, String passwordHash) {
        this(fullName, email, passwordHash, "AMATEUR");
    }

    Account(String fullName, String email, String passwordHash, String role) {
        this.fullName = fullName;
        this.email = email;
        this.passwordHash = passwordHash;
        this.role = role;
    }

    long id() { return id; }
    String fullName() { return fullName; }
    String email() { return email; }
    String passwordHash() { return passwordHash; }
    String role() { return role; }
    long version() { return version; }

    void linkTelegram(long telegramId) { this.telegramId = telegramId; }

    void changeEmail(String email) {
        this.email = email;
    }

    void changePassword(String passwordHash) {
        this.passwordHash = passwordHash;
    }
}
