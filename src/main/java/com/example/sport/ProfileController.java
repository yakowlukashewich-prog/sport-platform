package com.example.sport;

import java.security.Principal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
class ProfileController {
    record Suggestion(long id, String fullName, boolean hasPhoto) {}

    @GetMapping("/people/suggestions")
    @ResponseBody
    java.util.List<Suggestion> suggestions(Principal principal, @RequestParam String q,
                                           @RequestParam(defaultValue = "false") boolean athletes) {
        Account viewer = SecurityConfiguration.currentAccount(accounts, principal);
        boolean staff = !visits.assignedFacilities(viewer.id()).isEmpty();
        boolean admin = "ADMIN".equals(viewer.role());
        if (athletes ? !directory.isObserver(viewer.id()) && !admin
                : !admin && !staff && competitions.assignedOrganizations(viewer.id()).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if (q.isBlank() || q.length() > 254) return java.util.List.of();
        boolean observer = directory.isObserver(viewer.id());
        return directory.search(SecurityConfiguration.normalizeEmail(q), athletes).stream().limit(8)
            .map(p -> new Suggestion(p.id(), p.fullName(), p.hasPhoto() &&
                (admin || staff || viewer.id() == p.id() || (observer && (athletes || competitions.hasResults(p.id())))))).toList();
    }

    private static final int LOG_PAGE_SIZE = 25;
    private static final DateTimeFormatter LOG_TIME = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss")
        .withZone(ZoneId.of("Europe/Minsk"));
    private final AccountRepository accounts;
    private final AccessJournal journal;
    private final ProfileDirectory directory;
    private final Competitions competitions;
    private final FacilityVisits visits;
    private final DiscountBonuses bonuses;
    private final ProfilePhotos photos;
    private final CustomRoles customRoles;

    ProfileController(AccessJournal journal, AccountRepository accounts, ProfileDirectory directory, Competitions competitions,
                      FacilityVisits visits, DiscountBonuses bonuses, ProfilePhotos photos, CustomRoles customRoles) {
        this.accounts = accounts;
        this.journal = journal;
        this.directory = directory;
        this.competitions = competitions;
        this.visits = visits;
        this.bonuses = bonuses;
        this.photos = photos;
        this.customRoles = customRoles;
    }

    @GetMapping("/admin/users")
    String users(@RequestParam(defaultValue = "") String q, Model model) {
        model.addAttribute("people", directory.search(SecurityConfiguration.normalizeEmail(q), false));
        model.addAttribute("query", q);
        model.addAttribute("observerSearch", false);
        return "profile-directory";
    }

    @GetMapping("/admin/profile-views")
    String profileViews(@RequestParam(required = false) Long athleteId,
                        @RequestParam(defaultValue = "1") int page, Model model) {
        if (page < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        if (athleteId != null) {
            model.addAttribute("athleteName", account(athleteId).fullName());
        }
        var pageRows = directory.profileViews(athleteId, (page - 1L) * LOG_PAGE_SIZE, LOG_PAGE_SIZE + 1);
        model.addAttribute("logs", pageRows.stream().limit(LOG_PAGE_SIZE)
            .map(row -> new ProfileViewRow(LOG_TIME.format(row.viewedAt()), row.observerId(), row.observerName(),
                row.athleteId(), row.athleteName()))
            .toList());
        model.addAttribute("athleteId", athleteId);
        model.addAttribute("page", page);
        model.addAttribute("hasNext", pageRows.size() > LOG_PAGE_SIZE && page < Integer.MAX_VALUE);
        return "profile-views";
    }

    @GetMapping("/admin/users/{id}")
    String userDetail(@PathVariable long id, Model model) {
        Account person = account(id);
        LocalDate today = LocalDate.now(ZoneId.of("Europe/Minsk"));
        model.addAttribute("personName", person.fullName());
        model.addAttribute("email", person.email());
        model.addAttribute("accountId", id);
        addPhoto(person, model);
        model.addAttribute("administrator", "ADMIN".equals(person.role()));
        model.addAttribute("observer", directory.isObserver(id));
        model.addAttribute("directObserver", directory.isDirectObserver(id));
        model.addAttribute("facilities", visits.assignedFacilities(id));
        model.addAttribute("directFacilityIds", visits.directFacilityIds(id));
        model.addAttribute("organizations", competitions.assignedOrganizations(id));
        model.addAttribute("directOrganizationIds", competitions.directOrganizationIds(id));
        model.addAttribute("availableFacilities", visits.facilities());
        model.addAttribute("availableOrganizations", competitions.organizations());
        model.addAttribute("customRoles", customRoles.assigned(id));
        model.addAttribute("availableCustomRoles", customRoles.all());
        var results = competitions.results(id);
        model.addAttribute("results", results);
        model.addAttribute("activity", visits.history(id, LocalDate.of(1900, 1, 1), today, false, false));
        model.addAttribute("points", visits.points(id, today));
        model.addAttribute("bonuses", bonuses.userBonuses(id));
        model.addAttribute("today", today);
        return "admin-user-detail";
    }

    @PostMapping("/admin/users/{id}/observer")
    String observerAccess(Principal principal, @PathVariable long id, @RequestParam boolean enabled) {
        journal.change(principal, account(id).id(), AccessJournal.Permission.OBSERVER, null, enabled);
        return "redirect:/admin/users/" + id;
    }

    @GetMapping("/admin/roles")
    String roles(Model model) {
        model.addAttribute("roles", customRoles.all());
        model.addAttribute("facilities", visits.facilities());
        model.addAttribute("organizations", competitions.organizations());
        return "custom-roles";
    }

    @PostMapping("/admin/roles")
    String createRole(@RequestParam String name, @RequestParam(required = false) Long facilityId,
                      @RequestParam(required = false) Long organizationId,
                      @RequestParam(defaultValue = "false") boolean observer, RedirectAttributes flash) {
        String label = name.strip();
        String notice;
        if (label.isEmpty() || label.length() > 100) {
            notice = "Укажите название роли длиной до 100 символов.";
        } else if (facilityId == null && organizationId == null && !observer) {
            notice = "Выберите хотя бы одно право для роли.";
        } else {
            notice = customRoles.create(label, facilityId, organizationId, observer)
                ? "Роль создана." : "Роль с таким названием уже существует или выбранный объект недоступен.";
        }
        flash.addFlashAttribute("notice", notice);
        return "redirect:/admin/roles";
    }

    @PostMapping("/admin/users/{id}/custom-role")
    String customRole(Principal principal, @PathVariable long id, @RequestParam long roleId,
                      @RequestParam(defaultValue = "false") boolean remove, RedirectAttributes flash) {
        long accountId = account(id).id();
        boolean applied = journal.change(principal, accountId, AccessJournal.Permission.CUSTOM, roleId, !remove);
        String notice = applied ? (remove ? "Роль отозвана." : "Роль назначена.") : "Роль или назначение не найдены.";
        flash.addFlashAttribute("notice", notice);
        return "redirect:/admin/users/" + id;
    }

    @PostMapping("/admin/users/{id}/facility-access")
    String facilityAccess(Principal principal, @PathVariable long id, @RequestParam long facilityId,
                          @RequestParam(defaultValue = "false") boolean remove, RedirectAttributes flash) {
        Account person = account(id);
        if (remove) {
            journal.change(principal, person.id(), AccessJournal.Permission.FACILITY, facilityId, false);
            flash.addFlashAttribute("notice", "Доступ к ФОК отозван.");
        } else {
            flash.addFlashAttribute("notice", journal.change(principal, person.id(), AccessJournal.Permission.FACILITY, facilityId, true)
                ? "Доступ сотрудника ФОК открыт." : "ФОК не найден.");
        }
        return "redirect:/admin/users/" + id;
    }

    @PostMapping("/admin/users/{id}/organization-access")
    String organizationAccess(Principal principal, @PathVariable long id, @RequestParam long organizationId,
                              @RequestParam(defaultValue = "false") boolean remove, RedirectAttributes flash) {
        boolean changed = journal.change(principal, account(id).id(), AccessJournal.Permission.ORGANIZATION, organizationId, !remove);
        String notice = remove ? (changed ? "Доступ организатора отозван." : "Назначение не найдено.")
            : (changed ? "Доступ организатора открыт." : "Организация не найдена.");
        flash.addFlashAttribute("notice", notice);
        return "redirect:/admin/users/" + id;
    }

    @GetMapping("/sport-profile")
    String ownProfile(Principal principal, Model model) {
        Account person = current(principal);
        return sportProfile(person, model, false);
    }

    @GetMapping("/observer/athletes")
    String athletes(Principal principal, @RequestParam(defaultValue = "") String q, Model model) {
        requireObserver(current(principal).id());
        model.addAttribute("people", q.isBlank() ? java.util.List.of()
            : directory.search(SecurityConfiguration.normalizeEmail(q), true));
        model.addAttribute("query", q);
        model.addAttribute("observerSearch", true);
        return "profile-directory";
    }

    @GetMapping("/observer/athletes/{id}")
    String observe(Principal principal, @PathVariable long id, Model model) {
        long observer = current(principal).id();
        requireObserver(observer);
        Account athlete = account(id);
        String view = sportProfile(athlete, model, true);
        if (!directory.logView(observer, id)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return view;
    }

    private String sportProfile(Account person, Model model, boolean observed) {
        var best = new LinkedHashMap<String, Competitions.SportResult>();
        for (var result : competitions.results(person.id())) {
            best.putIfAbsent(result.sport(), result);
        }
        if (best.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        model.addAttribute("personName", person.fullName());
        model.addAttribute("best", best.values());
        model.addAttribute("observed", observed);
        addPhoto(person, model);
        return "sport-profile";
    }

    private void addPhoto(Account person, Model model) {
        model.addAttribute("photoAccountId", person.id());
        model.addAttribute("hasPhoto", photos.exists(person.id()));
    }

    private void requireObserver(long account) {
        if (!directory.isObserver(account)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
    }

    private Account current(Principal principal) {
        return SecurityConfiguration.currentAccount(accounts, principal);
    }

    private Account account(long id) {
        return accounts.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    record ProfileViewRow(String time, long observerId, String observerName, long athleteId, String athleteName) {}
}
