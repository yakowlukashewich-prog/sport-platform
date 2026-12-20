package com.example.sport;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.security.Principal;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@ConditionalOnProperty(name = "sport.telegram.enabled", havingValue = "true")
class TelegramAuthController {
    private final TelegramTickets tickets;
    private final AccountRepository accounts;
    private final String botUsername;
    private final HttpSessionSecurityContextRepository contexts = new HttpSessionSecurityContextRepository();

    TelegramAuthController(TelegramTickets tickets, AccountRepository accounts,
                           @Value("${sport.telegram.bot-username}") String botUsername) {
        this.tickets = tickets;
        this.accounts = accounts;
        if (!botUsername.matches("[a-zA-Z0-9_]+")) {
            throw new IllegalStateException("Задай SPORT_TG_USERNAME без @.");
        }
        this.botUsername = botUsername;
    }

    private void requireSession(String token, HttpServletRequest request) {
        var session = request.getSession(false);
        if (session == null || !token.equals(session.getAttribute("telegramLogin"))) {
            throw new ResponseStatusException(HttpStatus.GONE);
        }
    }

    private String deepLink(String purpose, String token) {
        return "https://t.me/" + botUsername + "?start=" + purpose + "_" + token;
    }

    @GetMapping("/settings/telegram")
    String settings(Principal principal, Model model) {
        Account account = SecurityConfiguration.currentAccount(accounts, principal);
        model.addAttribute("linked", account.telegramId() != null);
        return "telegram-settings";
    }

    @PostMapping("/settings/telegram/link")
    String link(Principal principal, RedirectAttributes flash) {
        Account account = SecurityConfiguration.currentAccount(accounts, principal);
        flash.addFlashAttribute("telegramLink", deepLink("link", tickets.create("link", account.id())));
        return "redirect:/settings/telegram";
    }

    @PostMapping("/settings/telegram/unlink")
    String unlink(Principal principal, RedirectAttributes flash) {
        tickets.unlink(SecurityConfiguration.currentAccount(accounts, principal).id());
        flash.addFlashAttribute("notice", "Telegram отвязан.");
        return "redirect:/settings/telegram";
    }

    @GetMapping("/telegram/login")
    String loginPage(Model model, HttpServletRequest request) {
        String token = tickets.create("login", null);
        request.getSession().setAttribute("telegramLogin", token);
        model.addAttribute("deepLink", deepLink("login", token));
        model.addAttribute("token", token);
        return "telegram-login";
    }

    @GetMapping("/telegram/login/{token}/status")
    @ResponseBody
    Map<String, String> status(@PathVariable String token, HttpServletRequest request) {
        requireSession(token, request);
        return Map.of("status", tickets.status(token));
    }

    @GetMapping("/telegram/login/{token}/complete")
    String complete(@PathVariable String token, HttpServletRequest request, HttpServletResponse response) {
        requireSession(token, request);
        long accountId = tickets.consumeLogin(token)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.GONE, "Ссылка входа недействительна"));
        Account account = accounts.findById(accountId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.GONE));
        request.getSession().removeAttribute("telegramLogin");
        request.changeSessionId();
        var user = new SecurityConfiguration.SignedInAccount(account);
        var authentication = UsernamePasswordAuthenticationToken.authenticated(user, null, user.getAuthorities());
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        contexts.saveContext(context, request, response);
        return "redirect:/";
    }
}
