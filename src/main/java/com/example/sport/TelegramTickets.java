package com.example.sport;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class TelegramTickets {
    private static final ZoneId MINSK = ZoneId.of("Europe/Minsk");
    private final JdbcClient jdbc;
    private final AccountRepository accounts;

    TelegramTickets(JdbcClient jdbc, AccountRepository accounts) {
        this.jdbc = jdbc;
        this.accounts = accounts;
    }

    record Ticket(String token, String purpose, Long accountId, OffsetDateTime expiresAt,
                  OffsetDateTime approvedAt, OffsetDateTime consumedAt) {}

    String create(String purpose, Long accountId) {
        String token = UUID.randomUUID().toString().replace("-", "");
        var now = OffsetDateTime.now(MINSK);
        jdbc.sql("DELETE FROM telegram_tickets WHERE expires_at <= :now").param("now", now).update();
        jdbc.sql("""
                INSERT INTO telegram_tickets (token, purpose, account_id, created_at, expires_at)
                VALUES (:token, :purpose, :account, :now, :expiry)
                """).param("token", token).param("purpose", purpose)
            .param("account", accountId, java.sql.Types.BIGINT)
            .param("now", now).param("expiry", now.plusMinutes(5)).update();
        return token;
    }

    private Optional<Ticket> find(String token) {
        return jdbc.sql("""
                SELECT token, purpose, account_id, expires_at, approved_at, consumed_at
                FROM telegram_tickets WHERE token = :token
                """).param("token", token).query(Ticket.class).optional();
    }

    @Transactional
    String link(String token, long telegramId) {
        var ticket = find(token).orElse(null);
        if (ticket == null || !"link".equals(ticket.purpose()) || ticket.accountId() == null) {
            return "Ссылка не найдена. Создай новую в настройках на сайте.";
        }
        var existing = accounts.findByTelegramId(telegramId).orElse(null);
        if (existing != null && existing.id() != ticket.accountId()) {
            return "Этот Telegram уже привязан к другому аккаунту.";
        }
        int consumed = jdbc.sql("""
                UPDATE telegram_tickets SET consumed_at = :now
                WHERE token = :token AND purpose = 'link' AND consumed_at IS NULL AND expires_at > :now
                """).param("now", OffsetDateTime.now(MINSK)).param("token", token).update();
        if (consumed != 1) {
            return "Ссылка устарела или уже использована. Создай новую в настройках.";
        }
        int linked = jdbc.sql("UPDATE accounts SET telegram_id = :tg WHERE id = :id AND telegram_id IS NULL")
            .param("tg", telegramId).param("id", ticket.accountId()).update();
        if (linked != 1) return "Аккаунт уже привязан. Сначала отвяжи Telegram в настройках.";
        String name = accounts.findById(ticket.accountId()).map(Account::fullName).orElse("аккаунту");
        return "Готово! Telegram привязан к аккаунту " + name + ". Команды: /help";
    }

    @Transactional
    String approveLogin(String token, long telegramId) {
        var account = accounts.findByTelegramId(telegramId).orElse(null);
        if (account == null) {
            return "Этот Telegram ещё не привязан. Создай аккаунт через /register и повтори вход на сайте. "
                + "Если аккаунт уже есть, войди на сайт и открой Настройки → Telegram.";
        }
        int approved = jdbc.sql("""
                UPDATE telegram_tickets SET account_id = :account, approved_at = :now
                WHERE token = :token AND purpose = 'login' AND approved_at IS NULL
                  AND consumed_at IS NULL AND expires_at > :now
                """).param("account", account.id()).param("now", OffsetDateTime.now(MINSK))
            .param("token", token).update();
        return approved == 1
            ? "Вход подтверждён для " + account.fullName() + ". Вернись на сайт — страница откроется сама."
            : "Ссылка устарела. Начни вход заново на сайте.";
    }

    @Transactional
    Optional<Long> consumeLogin(String token) {
        var ticket = find(token).orElse(null);
        if (ticket == null || !"login".equals(ticket.purpose()) || ticket.accountId() == null
                || ticket.approvedAt() == null || ticket.consumedAt() != null
                || ticket.expiresAt().isBefore(OffsetDateTime.now(MINSK))) {
            return Optional.empty();
        }
        int consumed = jdbc.sql("""
                UPDATE telegram_tickets SET consumed_at = :now WHERE token = :token AND consumed_at IS NULL
                """).param("now", OffsetDateTime.now(MINSK)).param("token", token).update();
        return consumed == 1 ? Optional.of(ticket.accountId()) : Optional.empty();
    }

    String status(String token) {
        var ticket = find(token).orElse(null);
        if (ticket == null || !"login".equals(ticket.purpose())) return "unknown";
        if (ticket.consumedAt() != null || ticket.expiresAt().isBefore(OffsetDateTime.now(MINSK))) return "expired";
        return ticket.approvedAt() != null ? "approved" : "pending";
    }

    @Transactional
    void unlink(long accountId) {
        jdbc.sql("UPDATE accounts SET telegram_id = NULL WHERE id = :id").param("id", accountId).update();
        jdbc.sql("DELETE FROM telegram_tickets WHERE account_id = :id").param("id", accountId).update();
    }
}
