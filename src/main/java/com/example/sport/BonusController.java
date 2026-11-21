package com.example.sport;

import java.security.Principal;
import java.time.LocalDate;
import java.time.ZoneId;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
class BonusController {
    private final AccountRepository accounts;
    private final FacilityVisits visits;
    private final DiscountBonuses bonuses;

    BonusController(AccountRepository accounts, FacilityVisits visits, DiscountBonuses bonuses) {
        this.accounts = accounts;
        this.visits = visits;
        this.bonuses = bonuses;
    }

    @GetMapping("/bonuses")
    String bonuses(Principal principal, Model model) {
        model.addAttribute("bonuses", bonuses.userBonuses(accountId(principal)));
        model.addAttribute("today", today());
        return "bonuses";
    }

    @GetMapping("/bonuses/catalog")
    String catalog(Principal principal, Model model) {
        model.addAttribute("offers", bonuses.catalog());
        model.addAttribute("balance", visits.points(accountId(principal), today()).balance());
        return "bonus-catalog";
    }

    @PostMapping("/bonuses/catalog/{offer}/buy")
    String buy(Principal principal, @PathVariable long offer, RedirectAttributes flash) {
        String notice = switch (bonuses.buy(offer, accountId(principal), today())) {
            case PURCHASED -> "Скидка приобретена. Она доступна в разделе «Бонусы».";
            case UNAVAILABLE -> "Предложение больше недоступно.";
            case INSUFFICIENT -> "Для покупки не хватает баллов.";
        };
        flash.addFlashAttribute("notice", notice);
        return "redirect:/bonuses/catalog";
    }

    @GetMapping("/staff/bonuses")
    String staffBonuses(Principal principal, Model model) {
        long staff = accountId(principal);
        var facilities = visits.assignedFacilities(staff);
        if (facilities.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        model.addAttribute("facilities", facilities);
        model.addAttribute("offers", bonuses.staffOffers(staff));
        return "staff-bonuses";
    }

    @PostMapping("/staff/bonuses")
    String create(Principal principal, @RequestParam long facilityId, @RequestParam int discount,
                  @RequestParam int cost, @RequestParam int days, RedirectAttributes flash) {
        if (discount < 1 || discount > 20 || cost < 1 || days < 1) {
            flash.addFlashAttribute("notice", "Укажите скидку от 1 до 20%, положительную цену и срок действия.");
        } else if (bonuses.create(facilityId, accountId(principal), discount, cost, days)) {
            flash.addFlashAttribute("notice", "Предложение опубликовано.");
        } else {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return "redirect:/staff/bonuses";
    }

    @PostMapping("/staff/bonuses/{offer}/disable")
    String disable(Principal principal, @PathVariable long offer, RedirectAttributes flash) {
        if (!bonuses.disable(offer, accountId(principal))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        flash.addFlashAttribute("notice", "Предложение отключено.");
        return "redirect:/staff/bonuses";
    }

    @GetMapping("/staff/bonuses/redeem")
    String redemption(Principal principal, @RequestParam(required = false) String email, Model model) {
        long staff = accountId(principal);
        if (visits.assignedFacilities(staff).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if (email != null && !email.isBlank()) {
            accounts.findByEmail(SecurityConfiguration.normalizeEmail(email)).ifPresent(visitor -> {
                var available = bonuses.redeemable(staff, visitor.id(), today());
                if (!available.isEmpty()) {
                    model.addAttribute("visitorName", visitor.fullName());
                    model.addAttribute("bonuses", available);
                }
            });
            model.addAttribute("searched", true);
        }
        model.addAttribute("email", email);
        return "redeem-bonus";
    }

    @PostMapping("/staff/bonuses/{bonus}/redeem")
    String redeem(Principal principal, @PathVariable long bonus, RedirectAttributes flash) {
        flash.addFlashAttribute("notice", bonuses.redeem(bonus, accountId(principal), today())
            ? "Скидка применена." : "Скидка недоступна для применения.");
        return "redirect:/staff/bonuses/redeem";
    }

    private long accountId(Principal principal) {
        return accounts.findByEmail(principal.getName()).orElseThrow().id();
    }

    private LocalDate today() {
        return LocalDate.now(ZoneId.of("Europe/Minsk"));
    }
}
