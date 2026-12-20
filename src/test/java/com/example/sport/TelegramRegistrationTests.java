package com.example.sport;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
    "SPORT_ADMIN_EMAIL=admin@example.org", "SPORT_ADMIN_PASSWORD=Integration-Only-42",
    "sport.telegram.enabled=true", "sport.telegram.polling=false",
    "sport.telegram.bot-username=TestSportBot",
    "spring.datasource.url=jdbc:h2:mem:telegram-reg;DB_CLOSE_DELAY=-1"
})
class TelegramRegistrationTests {
    @Autowired TelegramRegistration registration;
    @Autowired AccountRepository accounts;

    @Test
    void registerThroughDialogAndProtectExistingEmail() {
        long tg = 777002;
        assertTrue(registration.begin(tg).contains("Как тебя зовут"));
        assertTrue(registration.accept(tg, "Пётр Телеграмов").contains("email"));
        assertTrue(registration.accept(tg, "petr@example.org").contains("создан"));

        var account = accounts.findByTelegramId(tg).orElseThrow();
        assertEquals("Пётр Телеграмов", account.fullName());
        assertEquals("petr@example.org", account.email());

        // чужой email не должен привязаться к новому Telegram
        long tg2 = 777003;
        registration.begin(tg2);
        registration.accept(tg2, "Другой Человек");
        assertTrue(registration.accept(tg2, "petr@example.org").contains("занят"));
        assertTrue(accounts.findByTelegramId(tg2).isEmpty());
    }
    @Test
    void cancelRetryAndLoginWithGeneratedEmail() {
        long tg = 777004;
        registration.begin(tg);
        registration.accept(tg, "Анна");
        assertTrue(registration.cancel(tg).contains("отменена"));
        assertFalse(registration.inProgress(tg));
        registration.begin(tg);
        assertTrue(registration.accept(tg, " ").contains("ФИО"));
        registration.accept(tg, "Анна");
        assertTrue(registration.accept(tg, "a@@b").contains("корректный"));
        assertTrue(registration.accept(tg, "-").contains("создан"));
        assertFalse(registration.inProgress(tg));
        var account = accounts.findByTelegramId(tg).orElseThrow();
        assertEquals("tg_777004@telegram.local", account.email());
        assertTrue(registration.begin(tg).contains("уже зарегистрирован"));
        String token = tickets.create("login", null);
        assertTrue(tickets.approveLogin(token, tg).contains("подтверждён"));
        assertEquals(account.id(), tickets.consumeLogin(token).orElseThrow());
    }

    @Autowired TelegramTickets tickets;
}

