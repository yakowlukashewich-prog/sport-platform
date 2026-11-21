package com.example.sport;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.Principal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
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
    private final FacilityVisits visits;

    FacilityController(AccountRepository accounts, FacilityVisits visits) {
        this.accounts = accounts;
        this.visits = visits;
    }

    @GetMapping("/admin/facilities")
    String administration(Model model) {
        model.addAttribute("facilities", visits.facilities());
        model.addAttribute("staff", visits.staff());
        return "facilities";
    }

    @PostMapping("/admin/facilities")
    String createFacility(@RequestParam String name, @RequestParam(required = false) BigDecimal latitude,
                          @RequestParam(required = false) BigDecimal longitude, RedirectAttributes flash) {
        String cleaned = name.strip();
        String message = "Введите название ФОК длиной до 150 символов.";
        if (!cleaned.isEmpty() && cleaned.length() <= 150) {
            if ((latitude == null && longitude == null) || validLocation(latitude, longitude)) {
                message = visits.createFacility(cleaned, rounded(latitude), rounded(longitude))
                    ? "ФОК добавлен." : "ФОК с таким названием уже существует.";
            } else {
                message = "Укажите допустимые широту и долготу.";
            }
        }
        flash.addFlashAttribute("notice", message);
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
    String assignStaff(@RequestParam long facilityId, @RequestParam String email,
                       @RequestParam(defaultValue = "false") boolean remove, RedirectAttributes flash) {
        Account staff = findAccount(email);
        String message = "Пользователь с такой почтой не найден.";
        if (staff != null) {
            if (remove) {
                visits.removeStaff(facilityId, staff.id());
                message = "Доступ сотрудника отозван.";
            } else {
                message = visits.assignStaff(facilityId, staff.id())
                    ? "Сотруднику открыт доступ к ФОК." : "ФОК не найден.";
            }
        }
        flash.addFlashAttribute("notice", message);
        return "redirect:/admin/facilities";
    }

    @GetMapping("/staff/visits")
    String staffVisits(Principal principal, Model model) {
        List<FacilityVisits.Facility> facilities = visits.assignedFacilities(findAccount(principal.getName()).id());
        if (facilities.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        model.addAttribute("facilities", facilities);
        model.addAttribute("today", LocalDate.now(PLATFORM_ZONE));
        return "record-visit";
    }

    @PostMapping("/staff/visits")
    String recordVisit(Principal principal, @RequestParam long facilityId, @RequestParam String email,
                       @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                       RedirectAttributes flash) {
        long staffId = findAccount(principal.getName()).id();
        if (visits.assignedFacilities(staffId).stream().noneMatch(facility -> facility.id() == facilityId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        Account visitor = findAccount(email);
        LocalDate today = LocalDate.now(PLATFORM_ZONE);
        String message;
        if (date.isAfter(today) || date.getYear() < 1900) {
            message = "Укажите дату посещения с 1900 года по сегодняшний день.";
        } else if (visitor == null) {
            message = "Посетитель с такой почтой не найден.";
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

    @GetMapping({"/activity", "/points"})
    String history(Principal principal, jakarta.servlet.http.HttpServletRequest request, Model model,
                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                   @RequestParam(defaultValue = "false") boolean ascending) {
        long visitor = findAccount(principal.getName()).id();
        LocalDate today = LocalDate.now(PLATFORM_ZONE);
        boolean showPoints = request.getServletPath().equals("/points") || request.getRequestURI().equals(request.getContextPath() + "/points");
        model.addAttribute("showPoints", showPoints);
        model.addAttribute("from", from);
        model.addAttribute("to", to);
        model.addAttribute("ascending", ascending);
        model.addAttribute("visits", visits.history(visitor, from == null ? LocalDate.of(1900, 1, 1) : from,
            to == null ? today : to, ascending, showPoints));
        if (showPoints) {
            model.addAttribute("points", visits.points(visitor, today));
        }
        return "activity";
    }

    @GetMapping("/activity/calendar")
    String calendar(Principal principal, Model model,
                    @RequestParam(required = false) @DateTimeFormat(pattern = "uuuu-MM") YearMonth month) {
        YearMonth selected = MonthlyCalendar.select(month, PLATFORM_ZONE);
        var byDay = visits.history(findAccount(principal.getName()).id(), selected.atDay(1),
                selected.atEndOfMonth(), true, false).stream()
            .collect(Collectors.groupingBy(visit -> visit.entryDate().getDayOfMonth(),
                Collectors.mapping(visit -> "Посещение ФОК «" + visit.facility() + "»", Collectors.joining("\n"))));
        return MonthlyCalendar.view(model, selected, byDay, "Календарь активности", "/activity/calendar");
    }

    private Account findAccount(String email) {
        return accounts.findByEmail(SecurityConfiguration.normalizeEmail(email)).orElse(null);
    }
}
