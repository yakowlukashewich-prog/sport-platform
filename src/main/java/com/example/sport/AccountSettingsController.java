package com.example.sport;

import java.nio.charset.StandardCharsets;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;

@Controller
class AccountSettingsController {
    private final AccountRepository accounts;
    private final PasswordEncoder passwords;
    private final ProfilePhotos photos;

    AccountSettingsController(AccountRepository accounts, PasswordEncoder passwords, ProfilePhotos photos) {
        this.accounts = accounts;
        this.passwords = passwords;
        this.photos = photos;
    }

    @ModelAttribute
    void photoModel(Authentication auth, Model model) {
        long id = account(auth).id();
        model.addAttribute("photoAccountId", id);
        model.addAttribute("hasPhoto", photos.exists(id));
    }

    @GetMapping("/settings")
    String settings(Authentication auth, Model model) {
        model.addAttribute("emailForm", new EmailChange(auth.getName(), ""));
        model.addAttribute("passwordForm", new PasswordChange("", "", ""));
        return "account-settings";
    }

    @PostMapping("/settings/email")
    String email(@Valid @ModelAttribute("emailForm") EmailChange form, BindingResult errors, Authentication auth,
                 Model model, HttpServletRequest request, HttpServletResponse response) {
        Account account = account(auth);
        model.addAttribute("passwordForm", new PasswordChange("", "", ""));
        if (errors.hasErrors() || !verifyPassword(form.currentPassword(), account, errors)) {
            return "account-settings";
        }
        String email = SecurityConfiguration.normalizeEmail(form.email());
        if (email.equals(account.email())) {
            errors.rejectValue("email", "email.unchanged", "Укажите новый адрес почты.");
            return "account-settings";
        }
        account.changeEmail(email);
        try {
            accounts.saveAndFlush(account);
        } catch (OptimisticLockingFailureException exception) {
            return signOut(auth, request, response, "changed");
        } catch (DataIntegrityViolationException exception) {
            if (accounts.findByEmail(email).isEmpty()) {
                throw exception;
            }
            errors.rejectValue("email", "email.taken", "Аккаунт с этой почтой уже существует.");
            return "account-settings";
        }
        return signOut(auth, request, response, "emailChanged");
    }

    @PostMapping("/settings/password")
    String password(@Valid @ModelAttribute("passwordForm") PasswordChange form, BindingResult errors, Authentication auth,
                    Model model, HttpServletRequest request, HttpServletResponse response) {
        Account account = account(auth);
        model.addAttribute("emailForm", new EmailChange(account.email(), ""));
        if (errors.hasErrors() || !verifyPassword(form.currentPassword(), account, errors)) {
            return "account-settings";
        }
        if (tooLong(form.newPassword())) {
            errors.rejectValue("newPassword", "password.tooLong", "Сократите пароль до 72 байт в UTF-8.");
        } else if (!form.newPassword().equals(form.confirmation())) {
            errors.rejectValue("confirmation", "password.mismatch", "Пароли не совпадают.");
        } else if (form.newPassword().equals(form.currentPassword())) {
            errors.rejectValue("newPassword", "password.unchanged", "Укажите новый пароль.");
        }
        if (errors.hasErrors()) {
            return "account-settings";
        }
        account.changePassword(passwords.encode(form.newPassword()));
        try {
            accounts.saveAndFlush(account);
        } catch (OptimisticLockingFailureException exception) {
            return signOut(auth, request, response, "changed");
        }
        return signOut(auth, request, response, "passwordChanged");
    }

    private boolean verifyPassword(String password, Account account, BindingResult errors) {
        if (tooLong(password) || !passwords.matches(password, account.passwordHash())) {
            errors.rejectValue("currentPassword", "password.invalid", "Неверный текущий пароль.");
            return false;
        }
        return true;
    }

    private boolean tooLong(String password) {
        return password.getBytes(StandardCharsets.UTF_8).length > 72;
    }

    private Account account(Authentication auth) {
        return SecurityConfiguration.currentAccount(accounts, auth);
    }

    private String signOut(Authentication auth, HttpServletRequest request, HttpServletResponse response, String notice) {
        new SecurityContextLogoutHandler().logout(request, response, auth);
        return "redirect:/login?" + notice;
    }

    record EmailChange(
        @NotBlank(message = "Введите новый адрес почты.") @Email(message = "Проверьте адрес почты.")
        @Size(max = 254, message = "Максимум 254 символа.") String email,
        @NotBlank(message = "Введите текущий пароль.") String currentPassword
    ) {}

    record PasswordChange(
        @NotBlank(message = "Введите текущий пароль.") String currentPassword,
        @NotBlank(message = "Введите новый пароль.") @Size(min = 8, message = "Минимум 8 символов.") String newPassword,
        @NotBlank(message = "Повторите новый пароль.") String confirmation
    ) {}
}
