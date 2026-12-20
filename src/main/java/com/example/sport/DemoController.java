package com.example.sport;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

@Controller
@ConditionalOnProperty(name = "sport.demo.enabled", havingValue = "true")
class DemoController {
    private final AccountRepository accounts;
    private final HttpSessionSecurityContextRepository contexts = new HttpSessionSecurityContextRepository();

    DemoController(AccountRepository accounts) {
        this.accounts = accounts;
    }

    @GetMapping("/demo")
    String demo(@RequestParam(defaultValue = "visitor") String role, HttpServletRequest request, HttpServletResponse response) {
        String email = switch (role) {
            case "staff" -> DemoData.STAFF_EMAIL;
            case "organizer" -> DemoData.ORGANIZER_EMAIL;
            default -> DemoData.VISITOR_EMAIL;
        };
        Account account = accounts.findByEmail(email)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Демо-данные не найдены"));
        if (request.getSession(false) != null) {
            request.changeSessionId();
        }
        var user = new SecurityConfiguration.SignedInAccount(account);
        var authentication = UsernamePasswordAuthenticationToken.authenticated(user, null, user.getAuthorities());
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        contexts.saveContext(context, request, response);
        return "redirect:/";
    }
}