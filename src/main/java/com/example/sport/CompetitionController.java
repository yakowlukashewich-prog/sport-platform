package com.example.sport;

import java.security.Principal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
class CompetitionController {
    private static final ZoneId PLATFORM_ZONE = ZoneId.of("Europe/Minsk");
    private final AccountRepository accounts;
    private final AccessJournal journal;
    private final Competitions competitions;

    CompetitionController(AccountRepository accounts, Competitions competitions, AccessJournal journal) {
        this.accounts = accounts;
        this.journal = journal;
        this.competitions = competitions;
    }

    @GetMapping("/admin/organizations")
    String organizations(Model model) {
        model.addAttribute("organizations", competitions.organizations());
        model.addAttribute("memberships", competitions.memberships());
        return "organizations";
    }

    @PostMapping("/admin/organizations")
    String createOrganization(@RequestParam String name, RedirectAttributes flash) {
        name = name.strip();
        String notice = "Укажите название организации длиной до 150 символов.";
        if (!name.isEmpty() && name.length() <= 150) {
            notice = competitions.createOrganization(name) ? "Организация добавлена." : "Организация уже существует.";
        }
        flash.addFlashAttribute("notice", notice);
        return "redirect:/admin/organizations";
    }

    @PostMapping("/admin/organizations/staff")
    String membership(Principal principal, @RequestParam long organizationId, @RequestParam String email,
                      @RequestParam(defaultValue = "false") boolean remove, RedirectAttributes flash) {
        Account account = findAccount(email);
        String notice = "Пользователь с такой почтой не найден.";
        if (account != null) {
            boolean changed = journal.change(principal, account.id(), AccessJournal.Permission.ORGANIZATION, organizationId, !remove);
            notice = remove ? "Доступ организатора отозван."
                : changed ? "Доступ организатора открыт." : "Организация не найдена.";
        }
        flash.addFlashAttribute("notice", notice);
        return "redirect:/admin/organizations";
    }

    @GetMapping("/organizer/competitions")
    String organizedEvents(Principal principal, Model model) {
        long staff = accountId(principal);
        requireOrganizations(staff);
        model.addAttribute("events", competitions.organizedEvents(staff));
        return "organized-competitions";
    }

    @GetMapping("/organizer/competitions/{id}")
    String detail(Principal principal, @PathVariable long id, Model model) {
        long staff = accountId(principal);
        var event = competitions.organizedEvent(staff, id)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        model.addAttribute("event", event);
        model.addAttribute("participants", competitions.participants(staff, id));
        return "competition-detail";
    }

    @GetMapping("/organizer/competitions/new")
    String newEvent(Principal principal, Model model) {
        addFormModel(accountId(principal), model);
        model.addAttribute("submissionToken", UUID.randomUUID());
        model.addAttribute("rows", List.of(new Entry("", "", "", "")));
        return "new-competition";
    }

    @GetMapping(value = "/organizer/competitions/example.csv", produces = "text/csv;charset=UTF-8")
    ResponseEntity<String> csvExample(Principal principal) {
        requireOrganizations(accountId(principal));
        return ResponseEntity.ok().header("Content-Disposition", "attachment; filename=competition-results.csv")
            .body(CompetitionCsv.EXAMPLE);
    }

    @PostMapping("/organizer/competitions/csv")
    String previewCsv(Principal principal, @RequestParam long organizationId, @RequestParam UUID submissionToken,
                      @RequestParam(defaultValue = "") String sport, @RequestParam(defaultValue = "") String name,
                      @RequestParam(defaultValue = "") String venue,
                      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate heldOn,
                      @RequestParam MultipartFile csv, Model model) {
        long staff = accountId(principal);
        if (requireOrganizations(staff).stream().noneMatch(organization -> organization.id() == organizationId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        List<Entry> rows = List.of(new Entry("", "", "", ""));
        try {
            rows = CompetitionCsv.read(csv);
            List<String> errors = new ArrayList<>();
            validateParticipants(rows, errors);
            if (errors.isEmpty()) {
                model.addAttribute("csvNotice", "Проверьте импортированные строки и нажмите «Опубликовать».");
            } else {
                model.addAttribute("csvErrors", errors);
            }
        } catch (IllegalArgumentException exception) {
            model.addAttribute("error", exception.getMessage());
        }
        return populateForm(staff, organizationId, sport, name, venue, heldOn, rows, submissionToken, model);
    }

    @PostMapping("/organizer/competitions")
    String publish(Principal principal, @RequestParam long organizationId, @RequestParam String sport,
                   @RequestParam String name, @RequestParam String venue, @RequestParam UUID submissionToken,
                   @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate heldOn,
                   @RequestParam MultiValueMap<String, String> submitted, Model model, RedirectAttributes flash) {
        long staff = accountId(principal);
        if (requireOrganizations(staff).stream().noneMatch(organization -> organization.id() == organizationId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        var existing = competitions.publishedSubmission(organizationId, staff, submissionToken);
        if (existing.isPresent()) {
            return published(existing.get(), true, flash);
        }

        var emails = submitted.getOrDefault("email", List.of());
        var values = submitted.getOrDefault("result", List.of());
        var places = submitted.getOrDefault("place", List.of());
        var distinctions = submitted.getOrDefault("distinction", List.of());
        int count = emails.size();
        if (count == 0 || count > CompetitionCsv.MAX_ROWS || count != values.size() || count != places.size() || count != distinctions.size()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Укажите от 1 до 200 строк участников.");
        }

        sport = sport.strip();
        name = name.strip();
        venue = venue.strip();
        var rows = new ArrayList<Entry>();
        for (int i = 0; i < count; i++) {
            rows.add(new Entry(emails.get(i).strip(), values.get(i).strip(), places.get(i).strip(), distinctions.get(i).strip()));
        }

        List<Competitions.Submission> results;
        try {
            if (sport.isEmpty() || sport.length() > 100 || name.isEmpty() || name.length() > 150
                    || venue.length() > 150 || heldOn.isAfter(today()) || heldOn.getYear() < 1900) {
                throw new IllegalArgumentException("Проверьте вид спорта, название, место и дату соревнования.");
            }
            List<String> errors = new ArrayList<>();
            results = validateParticipants(rows, errors);
            if (!errors.isEmpty()) throw new IllegalArgumentException(errors.getFirst());
        } catch (IllegalArgumentException exception) {
            model.addAttribute("error", exception.getMessage());
            return populateForm(staff, organizationId, sport, name, venue, heldOn, rows, submissionToken, model);
        }

        try {
            long event = competitions.publish(organizationId, staff, submissionToken, sport, name, venue, heldOn,
                    today(), results)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
            return published(event, false, flash);
        } catch (DuplicateKeyException exception) {
            long event = competitions.publishedSubmission(organizationId, staff, submissionToken)
                .orElseThrow(() -> exception);
            return published(event, true, flash);
        }
    }

    private String published(long event, boolean repeat, RedirectAttributes flash) {
        flash.addFlashAttribute("notice", repeat ? "Это соревнование уже опубликовано."
            : "Соревнование и результаты опубликованы.");
        return "redirect:/organizer/competitions/" + event;
    }

    @GetMapping("/competitions")
    String personalResults(Principal principal, @RequestParam(defaultValue = "false") boolean byPlace, Model model) {
        var results = competitions.results(accountId(principal));
        if (!byPlace) {
            results = results.stream().sorted(Comparator.comparing(Competitions.SportResult::heldOn).reversed()).toList();
        }
        model.addAttribute("results", results);
        model.addAttribute("byPlace", byPlace);
        return "competition-results";
    }

    @GetMapping("/competitions/calendar")
    String calendar(Principal principal, Model model,
                    @RequestParam(required = false) @DateTimeFormat(pattern = "uuuu-MM") YearMonth month) {
        YearMonth selected = MonthlyCalendar.select(month, PLATFORM_ZONE);
        var byDay = competitions.results(accountId(principal)).stream()
            .filter(result -> YearMonth.from(result.heldOn()).equals(selected))
            .collect(Collectors.groupingBy(result -> result.heldOn().getDayOfMonth(),
                Collectors.mapping(Competitions.SportResult::name, Collectors.joining("\n"))));
        return MonthlyCalendar.view(model, selected, byDay, "Календарь соревнований", "/competitions/calendar");
    }

    private String populateForm(long staff, long organization, String sport, String name, String venue,
                                LocalDate heldOn, List<Entry> rows, UUID token, Model model) {
        addFormModel(staff, model);
        model.addAttribute("selectedOrganization", organization);
        model.addAttribute("sport", sport);
        model.addAttribute("eventName", name);
        model.addAttribute("venue", venue);
        model.addAttribute("heldOn", heldOn);
        model.addAttribute("rows", rows);
        model.addAttribute("submissionToken", token);
        return "new-competition";
    }

    private List<Competitions.Submission> validateParticipants(List<Entry> rows, List<String> errors) {
        var results = new ArrayList<Competitions.Submission>();
        var seen = new HashSet<Long>();
        for (int i = 0; i < rows.size(); i++) {
            Entry row = rows.get(i);
            int number = i + 1;
            Account participant = findAccount(row.email());
            if (participant == null || !seen.add(participant.id())) {
                errors.add("Строка " + number + ". Укажите почту зарегистрированного участника без повторов.");
                continue;
            }
            int place;
            try {
                place = Integer.parseInt(row.place());
            } catch (NumberFormatException exception) {
                place = 0;
            }
            if (place < 1 || row.result().isEmpty() || row.result().length() > 150 || row.distinction().length() > 100) {
                errors.add("Строка " + number + ". Укажите результат, положительное место и проверьте длину разряда.");
                continue;
            }
            results.add(new Competitions.Submission(participant.id(), row.result(), place, row.distinction()));
        }
        return results;
    }

    private List<Competitions.Organization> requireOrganizations(long staff) {
        var organizations = competitions.assignedOrganizations(staff);
        if (organizations.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return organizations;
    }

    private void addFormModel(long staff, Model model) {
        model.addAttribute("organizations", requireOrganizations(staff));
        model.addAttribute("today", today());
    }

    private Account findAccount(String email) {
        return accounts.findByEmail(SecurityConfiguration.normalizeEmail(email)).orElse(null);
    }

    private long accountId(Principal principal) {
        return SecurityConfiguration.currentAccount(accounts, principal).id();
    }

    private LocalDate today() {
        return LocalDate.now(PLATFORM_ZONE);
    }

    record Entry(String email, String result, String place, String distinction) {}
}
