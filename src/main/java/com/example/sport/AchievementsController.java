package com.example.sport;

import java.security.Principal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
class AchievementsController {
    private final AccountRepository accounts;
    private final Gamification gamification;

    AchievementsController(AccountRepository accounts, Gamification gamification) {
        this.accounts = accounts;
        this.gamification = gamification;
    }

    @GetMapping("/achievements")
    String achievements(Principal principal, Model model) {
        Account account = SecurityConfiguration.currentAccount(accounts, principal);
        model.addAttribute("personName", account.fullName());
        model.addAttribute("summary", gamification.summary(account.id()));
        return "achievements";
    }
}
