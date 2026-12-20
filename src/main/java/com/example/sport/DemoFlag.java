package com.example.sport;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

@ControllerAdvice
class DemoFlag {
    private final boolean enabled;

    DemoFlag(@Value("${sport.demo.enabled:false}") boolean enabled) {
        this.enabled = enabled;
    }

    @ModelAttribute("demoEnabled")
    boolean demoEnabled() {
        return enabled;
    }
}