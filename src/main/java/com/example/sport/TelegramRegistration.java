package com.example.sport;

import jakarta.validation.Validator;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
class TelegramRegistration {
    private record Address(@NotBlank @Email String value) {}
    private final Validator validator;
    private record Pending(String fullName) {}

    private final Map<Long, Pending> pending = new ConcurrentHashMap<>();
    private final AccountRepository accounts;
    private final PasswordEncoder passwords;

    TelegramRegistration(AccountRepository accounts, PasswordEncoder passwords, Validator validator) {
        this.validator = validator;
        this.accounts = accounts;
        this.passwords = passwords;
    }

    boolean inProgress(long telegramId) {
        return pending.containsKey(telegramId);
    }

    String begin(long telegramId) {
        if (accounts.findByTelegramId(telegramId).isPresent()) {
            return "Ты уже зарегистрирован. Команда /me покажет аккаунт.";
        }
        pending.put(telegramId, new Pending(null));
        return "Создаём аккаунт. Как тебя зовут? Отправь ФИО (например: Анна Ковалёва). Для отмены: /cancel";
    }

    String accept(long telegramId, String text) {
        var state = pending.get(telegramId);
        if (state == null) return null;
        String input = text.strip();

        if (state.fullName() == null) {
            if (input.isEmpty() || input.length() > 150) {
                return "ФИО должно быть от 1 до 150 символов. Попробуй ещё раз или /cancel.";
            }
            pending.put(telegramId, new Pending(input));
            return "Отправь email — он нужен, чтобы сотрудник ФОК записывал посещения, а организатор добавлял результаты. "
                + "Или отправь «-», чтобы создать служебный адрес.";
        }

        String email;
        if (input.equals("-") || input.equalsIgnoreCase("пропустить")) {
            email = "tg_" + telegramId + "@telegram.local";
        } else {
            email = SecurityConfiguration.normalizeEmail(input);
            if (email.length() > 254 || !validator.validate(new Address(email)).isEmpty() || email.endsWith("@telegram.local")) {
                return "Похоже, это не email. Отправь корректный адрес или «-». Для отмены: /cancel";
            }
            if (accounts.findByEmail(email).isPresent()) {
                return "Этот email уже занят. Если это твой аккаунт — войди на сайт и привяжи Telegram в настройках. "
                    + "Иначе отправь другой email или «-».";
            }
        }

        var account = new Account(state.fullName(), email, passwords.encode(UUID.randomUUID().toString()));
        account.linkTelegram(telegramId);
        try {
            accounts.saveAndFlush(account);
        } catch (DataIntegrityViolationException exception) {
            pending.remove(telegramId);
            return "Не удалось создать аккаунт (email или Telegram уже используется). Начни заново: /register";
        }
        pending.remove(telegramId);
        return "Готово, " + state.fullName() + "! Аккаунт создан.\nПочта: " + email
            + "\nВход на сайт — через кнопку «Войти через Telegram». Команды: /me, /help";
    }

    String cancel(long telegramId) {
        return pending.remove(telegramId) != null ? "Регистрация отменена." : "Нет активной регистрации.";
    }
}
