package com.example.sport;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.Principal;
import java.time.LocalDate;
import java.time.DayOfWeek;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
class FacilityController {
    private static final ZoneId PLATFORM_ZONE = ZoneId.of("Europe/Minsk");
    private static final BigDecimal MAX_LATITUDE = new BigDecimal("85.051128");
    private static final BigDecimal MAX_LONGITUDE = BigDecimal.valueOf(180);
    private final AccountRepository accounts;
    private final AccessJournal journal;
    private final FacilityVisits visits;
    private final ProfileDirectory directory;

    FacilityController(AccessJournal journal, AccountRepository accounts, FacilityVisits visits, ProfileDirectory directory) {
        this.accounts = accounts;
        this.journal = journal;
        this.visits = visits;
        this.directory = directory;
    }

    @GetMapping("/admin/facilities")
    String administration(Model model) {
        model.addAttribute("facilities", visits.facilities());
        model.addAttribute("staff", visits.staff());
        return "facilities";
    }

    @PostMapping("/admin/facilities")
    String createFacility(@RequestParam String name, @RequestParam(defaultValue = "") String city,
                          @RequestParam(required = false) BigDecimal latitude,
                          @RequestParam(required = false) BigDecimal longitude, RedirectAttributes flash) {
        String cleaned = name.strip();
        city = city.strip();
        String message = "Введите название ФОК длиной до 150 символов.";
        if (!cleaned.isEmpty() && cleaned.length() <= 150) {
            if (city.length() > 100) {
                message = "Укажите город длиной до 100 символов.";
            } else if ((latitude == null && longitude == null) || validLocation(latitude, longitude)) {
                message = visits.createFacility(cleaned, rounded(latitude), rounded(longitude), city.isEmpty() ? null : city)
                    ? "ФОК добавлен." : "ФОК с таким названием уже существует.";
            } else {
                message = "Укажите допустимые широту и долготу.";
            }
        }
        flash.addFlashAttribute("notice", message);
        return "redirect:/admin/facilities";
    }

    @PostMapping("/admin/facilities/city")
    String setCity(@RequestParam long facilityId, @RequestParam String city, RedirectAttributes flash) {
        String cleaned = city.strip();
        String notice = "Укажите город длиной до 100 символов.";
        if (!cleaned.isEmpty() && cleaned.length() <= 100) {
            notice = visits.setCity(facilityId, cleaned) ? "Город ФОК сохранён." : "ФОК не найден.";
        }
        flash.addFlashAttribute("notice", notice);
        return "redirect:/admin/facilities";
    }

    @PostMapping("/admin/facilities/location")
    String setLocation(@RequestParam long facilityId, @RequestParam BigDecimal latitude,
                       @RequestParam BigDecimal longitude, RedirectAttributes flash) {
        String message = "Укажите допустимые широту и долготу.";
        if (validLocation(latitude, longitude)) {
            message = visits.setLocation(facilityId, rounded(latitude), rounded(longitude))
                ? "Точка ФОК сохранена." : "ФОК не найден.";
        }
        flash.addFlashAttribute("notice", message);
        return "redirect:/admin/facilities";
    }

    private boolean validLocation(BigDecimal latitude, BigDecimal longitude) {
        return latitude != null && longitude != null && latitude.abs().compareTo(MAX_LATITUDE) <= 0
            && longitude.abs().compareTo(MAX_LONGITUDE) <= 0;
    }

    private BigDecimal rounded(BigDecimal coordinate) {
        return coordinate == null ? null : coordinate.setScale(6, RoundingMode.HALF_UP);
    }

    @PostMapping("/admin/facilities/staff")
    String assignStaff(Principal principal, @RequestParam long facilityId, @RequestParam String email,
                       @RequestParam(defaultValue = "false") boolean remove, RedirectAttributes flash) {
        Account staff = findAccount(email);
        String message = "Пользователь не найден или есть тёзки. Уточните ФИО и номер профиля.";
        if (staff != null) {
            if (remove) {
                journal.change(principal, staff.id(), AccessJournal.Permission.FACILITY, facilityId, false);
                message = "Доступ сотрудника отозван.";
            } else {
                message = journal.change(principal, staff.id(), AccessJournal.Permission.FACILITY, facilityId, true)
                    ? "Сотруднику открыт доступ к ФОК." : "ФОК не найден.";
            }
        }
        flash.addFlashAttribute("notice", message);
        return "redirect:/admin/facilities";
    }

    @GetMapping("/staff/visits")
    String staffVisits(Principal principal, Model model, @RequestParam(defaultValue = "") String q,
                       @RequestParam(defaultValue = "") String email) {
        List<FacilityVisits.Facility> facilities = visits.assignedFacilities(SecurityConfiguration.currentAccount(accounts, principal).id());
        if (facilities.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        model.addAttribute("facilities", facilities);
        model.addAttribute("today", LocalDate.now(PLATFORM_ZONE));
        model.addAttribute("query", q);
        model.addAttribute("email", email);
        if (!q.isBlank()) {
            model.addAttribute("matches", directory.search(SecurityConfiguration.normalizeEmail(q), false));
        }
        return "record-visit";
    }

    @PostMapping("/staff/visits")
    String recordVisit(Principal principal, @RequestParam long facilityId, @RequestParam String email,
                       @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                       RedirectAttributes flash) {
        long staffId = SecurityConfiguration.currentAccount(accounts, principal).id();
        if (visits.assignedFacilities(staffId).stream().noneMatch(facility -> facility.id() == facilityId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        Account visitor = findAccount(email);
        LocalDate today = LocalDate.now(PLATFORM_ZONE);
        String message;
        if (date.isAfter(today) || date.getYear() < 1900) {
            message = "Укажите дату посещения с 1900 года по сегодняшний день.";
        } else if (visitor == null) {
            message = "Посетитель не найден или есть тёзки. Уточните ФИО и номер профиля.";
        } else {
            message = switch (visits.record(facilityId, staffId, visitor.id(), date, today)) {
                case RECORDED -> "Посещение записано.";
                case DUPLICATE -> "Посещение этого ФОК за эту дату уже записано.";
                case FORBIDDEN -> throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            };
        }
        flash.addFlashAttribute("notice", message);
        return "redirect:/staff/visits";
    }

    @GetMapping("/staff/visitors")
    String visitors(Principal principal, Model model, @RequestParam(required = false) Long facilityId,
                    @RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "") String email) {
        long staff = SecurityConfiguration.currentAccount(accounts, principal).id();
        var facilities = visits.assignedFacilities(staff);
        if (facilities.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        var selected = facilityId == null ? facilities.getFirst() : facilities.stream()
            .filter(facility -> facility.id() == facilityId).findFirst()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
        LocalDate today = LocalDate.now(PLATFORM_ZONE);
        model.addAttribute("facilities", facilities);
        model.addAttribute("selected", selected);
        model.addAttribute("query", q);
        model.addAttribute("email", email);
        model.addAttribute("today", today);
        model.addAttribute("visitors", visits.visitors(selected.id(), staff, SecurityConfiguration.normalizeEmail(q)));
        model.addAttribute("discounts", visits.visitorDiscounts(selected.id(), staff, today).stream()
            .collect(Collectors.groupingBy(FacilityVisits.VisitorDiscount::accountId)));
        return "facility-visitors";
    }

    @PostMapping("/staff/visitors/benefits")
    String saveBenefits(Principal principal, @RequestParam long facilityId, @RequestParam String email,
                        @RequestParam(required = false) Integer remaining, @RequestParam(required = false) Integer discount,
                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate expiresOn,
                        RedirectAttributes flash) {
        long staff = SecurityConfiguration.currentAccount(accounts, principal).id();
        if (visits.assignedFacilities(staff).stream().noneMatch(facility -> facility.id() == facilityId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        String notice;
        if ((remaining == null && discount == null) || (remaining != null && remaining < 0)) {
            notice = "Укажите неотрицательный остаток занятий или скидку.";
        } else if ((discount == null) != (expiresOn == null)
                || (discount != null && (discount < 1 || discount > 20
                    || !expiresOn.isAfter(LocalDate.now(PLATFORM_ZONE)) || expiresOn.getYear() > 9999))) {
            notice = "Укажите скидку от 1 до 20% и дату окончания позже сегодняшнего дня.";
        } else {
            Account visitor = findAccount(email);
            if (visitor == null) {
                notice = "Посетитель не найден или есть тёзки. Уточните ФИО и номер профиля.";
            } else if (visits.saveBenefits(facilityId, staff, visitor.id(), remaining, discount, expiresOn)) {
                notice = "Абонемент и скидка обновлены в соответствии с заполненными полями.";
            } else {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            }
        }
        flash.addAttribute("facilityId", facilityId);
        flash.addFlashAttribute("notice", notice);
        return "redirect:/staff/visitors";
    }

    @GetMapping({"/activity", "/points"})
    String history(Principal principal, jakarta.servlet.http.HttpServletRequest request, Model model,
                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                   @RequestParam(defaultValue = "false") boolean ascending) {
        long visitor = SecurityConfiguration.currentAccount(accounts, principal).id();
        LocalDate today = LocalDate.now(PLATFORM_ZONE);
        boolean showPoints = request.getServletPath().equals("/points") || request.getRequestURI().equals(request.getContextPath() + "/points");
        model.addAttribute("showPoints", showPoints);
        model.addAttribute("from", from);
        model.addAttribute("to", to);
        model.addAttribute("ascending", ascending);
        model.addAttribute("thisWeek", today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)));
        model.addAttribute("thisMonth", today.withDayOfMonth(1));
        model.addAttribute("thisYear", today.withDayOfYear(1));
        model.addAttribute("today", today);
        model.addAttribute("historyPath", showPoints ? "/points" : "/activity");
        model.addAttribute("visits", visits.history(visitor, from == null ? LocalDate.of(1900, 1, 1) : from,
            to == null ? today : to, ascending, showPoints));
        if (showPoints) {
            model.addAttribute("points", visits.points(visitor, today));
            model.addAttribute("expiringSoon", visits.expiringSoon(visitor, today));
        }
        return "activity";
    }

    @GetMapping("/activity/calendar")
    String calendar(Principal principal, Model model,
                    @RequestParam(required = false) @DateTimeFormat(pattern = "uuuu-MM") YearMonth month) {
        YearMonth selected = MonthlyCalendar.select(month, PLATFORM_ZONE);
        var byDay = visits.history(SecurityConfiguration.currentAccount(accounts, principal).id(), selected.atDay(1),
                selected.atEndOfMonth(), true, false).stream()
            .collect(Collectors.groupingBy(visit -> visit.entryDate().getDayOfMonth(),
                Collectors.mapping(visit -> "Посещение ФОК «" + visit.facility() + "»", Collectors.joining("\n"))));
        return MonthlyCalendar.view(model, selected, byDay, "Календарь активности", "/activity/calendar");
    }

    private Account findAccount(String email) {
        return accounts.resolveParticipant(email).orElse(null);
    }
}
