package com.example.sport;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

@ControllerAdvice
class TelegramFlag {
    private final boolean enabled;

    TelegramFlag(@Value("${sport.telegram.enabled:false}") boolean enabled) {
        this.enabled = enabled;
    }

    @ModelAttribute("telegramEnabled")
    boolean telegramEnabled() {
        return enabled;
    }
}
