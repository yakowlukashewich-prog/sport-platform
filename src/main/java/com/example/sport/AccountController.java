package com.example.sport;

import java.nio.charset.StandardCharsets;
import java.security.Principal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;

@Controller
class AccountController {
    private final AccountRepository accounts;
    private final PasswordEncoder passwords;
    private final FacilityVisits visits;
    private final Competitions competitions;
    private final ProfileDirectory directory;
    private final CustomRoles customRoles;

    AccountController(AccountRepository accounts, PasswordEncoder passwords, FacilityVisits visits,
                      Competitions competitions, ProfileDirectory directory, CustomRoles customRoles) {
        this.accounts = accounts;
        this.passwords = passwords;
        this.visits = visits;
        this.competitions = competitions;
        this.directory = directory;
        this.customRoles = customRoles;
    }

    @GetMapping("/login")
    String login() {
        return "login";
    }

    @GetMapping("/preview")
    String preview() {
        return "preview";
    }

    @GetMapping("/register")
    String registration(Model model) {
        model.addAttribute("registration", new Registration("", "", ""));
        return "register";
    }

    @PostMapping("/register")
    String register(@Valid @ModelAttribute("registration") Registration form, BindingResult errors) {
        if (form.password() != null && form.password().getBytes(StandardCharsets.UTF_8).length > 72) {
            errors.rejectValue("password", "password.tooLong", "Сократите пароль до 72 байт в UTF-8.");
        }
        if (errors.hasErrors()) {
            return "register";
        }

        String email = SecurityConfiguration.normalizeEmail(form.email());
        try {
            accounts.saveAndFlush(new Account(form.fullName().strip(), email, passwords.encode(form.password())));
        } catch (DataIntegrityViolationException exception) {
            if (accounts.findByEmail(email).isEmpty()) {
                throw exception;
            }
            errors.rejectValue("email", "email.taken", "Аккаунт с этой почтой уже существует.");
            return "register";
        }
        return "redirect:/login?registered";
    }

    @GetMapping("/")
    String dashboard(Principal principal, Model model) {
        Account account = SecurityConfiguration.currentAccount(accounts, principal);
        model.addAttribute("expiringSoon", visits.expiringSoon(account.id(),
            java.time.LocalDate.now(java.time.ZoneId.of("Europe/Minsk"))));
        model.addAttribute("fullName", account.fullName());
        model.addAttribute("email", account.email());
        model.addAttribute("administrator", "ADMIN".equals(account.role()));
        model.addAttribute("staff", !visits.assignedFacilities(account.id()).isEmpty());
        model.addAttribute("organizer", !competitions.assignedOrganizations(account.id()).isEmpty());
        model.addAttribute("professional", competitions.hasResults(account.id()));
        model.addAttribute("observer", directory.isObserver(account.id()));
        model.addAttribute("customRoles", customRoles.assigned(account.id()));
        return "dashboard";
    }

    record Registration(
        @NotBlank(message = "Введите ФИО.") @Size(max = 150, message = "Максимум 150 символов.") String fullName,
        @NotBlank(message = "Введите почту.") @Email(message = "Проверьте адрес почты.")
        @Size(max = 254, message = "Максимум 254 символа.") String email,
        @NotBlank(message = "Введите пароль.") @Size(min = 8, message = "Минимум 8 символов.") String password
    ) {}
}
