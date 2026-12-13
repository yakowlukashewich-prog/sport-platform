package com.example.sport;

import java.security.Principal;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Controller;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Service
class ProtocolEdits {
    private final JdbcClient jdbc;

    ProtocolEdits(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<Result> results(long staff, long event) {
        return jdbc.sql("""
                SELECT a.id, a.full_name, r.result, r.place, COALESCE(r.distinction, '') AS distinction, r.edit_version
                FROM competition_results r
                JOIN accounts a ON a.id = r.account_id
                JOIN competitions c ON c.id = r.competition_id
                JOIN organization_access access ON access.organization_id = c.organization_id AND access.account_id = :staff
                WHERE c.id = :event ORDER BY r.place, a.full_name, a.id
                """).param("staff", staff).param("event", event).query(Result.class).list();
    }

    List<Change> changes(long staff, long event) {
        return jdbc.sql("""
                SELECT h.changed_at, person.full_name AS participant, editor.full_name AS editor,
                       h.old_result, h.old_place, h.old_distinction, h.new_result, h.new_place, h.new_distinction
                FROM competition_result_changes h
                JOIN accounts person ON person.id = h.account_id
                JOIN accounts editor ON editor.id = h.editor_id
                JOIN competitions c ON c.id = h.competition_id
                JOIN organization_access access ON access.organization_id = c.organization_id AND access.account_id = :staff
                WHERE c.id = :event ORDER BY h.changed_at DESC, h.id DESC
                """).param("staff", staff).param("event", event).query(Change.class).list();
    }

    @Transactional
    boolean edit(long staff, long event, long participant, long version, String result, int place, String distinction) {
        Result previous = results(staff, event).stream().filter(row -> row.id() == participant)
            .findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (version != previous.editVersion()) return false;
        if (previous.result().equals(result) && previous.place() == place && previous.distinction().equals(distinction)) {
            return true;
        }
        int updated = jdbc.sql("""
                UPDATE competition_results SET result = :result, place = :place, distinction = :distinction,
                    edit_version = edit_version + 1
                WHERE competition_id = :event AND account_id = :participant AND edit_version = :version
                  AND EXISTS (SELECT 1 FROM competitions c JOIN organization_access access
                    ON access.organization_id = c.organization_id AND access.account_id = :staff WHERE c.id = :event)
                """).param("event", event).param("participant", participant).param("version", version).param("staff", staff)
            .param("result", result).param("place", place).param("distinction", distinction).update();
        if (updated == 0) return false;
        jdbc.sql("""
                INSERT INTO competition_result_changes (competition_id, account_id, editor_id,
                    old_result, old_place, old_distinction, new_result, new_place, new_distinction)
                VALUES (:event, :participant, :staff, :oldResult, :oldPlace, :oldDistinction, :result, :place, :distinction)
                """).param("event", event).param("participant", participant).param("staff", staff)
            .param("oldResult", previous.result()).param("oldPlace", previous.place()).param("oldDistinction", previous.distinction())
            .param("result", result).param("place", place).param("distinction", distinction).update();
        return true;
    }

    record Result(long id, String fullName, String result, int place, String distinction, long editVersion) {}
    record Change(OffsetDateTime changedAt, String participant, String editor, String oldResult, int oldPlace,
                  String oldDistinction, String newResult, int newPlace, String newDistinction) {}
}

@Controller
class ProtocolEditController {
    private final AccountRepository accounts;
    private final Competitions competitions;
    private final ProtocolEdits protocols;

    ProtocolEditController(AccountRepository accounts, Competitions competitions, ProtocolEdits protocols) {
        this.accounts = accounts;
        this.competitions = competitions;
        this.protocols = protocols;
    }

    @GetMapping("/organizer/competitions/{id}/edit")
    String form(Principal principal, @PathVariable long id, Model model) {
        long staff = SecurityConfiguration.currentAccount(accounts, principal).id();
        model.addAttribute("event", competitions.organizedEvent(staff, id)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)));
        model.addAttribute("results", protocols.results(staff, id));
        model.addAttribute("changes", protocols.changes(staff, id));
        model.addAttribute("minsk", ZoneId.of("Europe/Minsk"));
        return "edit-protocol";
    }

    @PostMapping("/organizer/competitions/{id}/edit")
    String save(Principal principal, @PathVariable long id, @RequestParam long participant,
                @RequestParam long version, @RequestParam String result, @RequestParam int place,
                @RequestParam(defaultValue = "") String distinction, RedirectAttributes flash) {
        long staff = SecurityConfiguration.currentAccount(accounts, principal).id();
        if (competitions.organizedEvent(staff, id).isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        result = result.strip();
        distinction = distinction.strip();
        if (result.isEmpty() || result.length() > 150 || place < 1 || distinction.length() > 100) {
            flash.addFlashAttribute("notice", "Проверьте результат, место и длину разряда.");
        } else {
            flash.addFlashAttribute("notice", protocols.edit(staff, id, participant, version, result, place, distinction)
                ? "Результат сохранён." : "Результат изменился. Проверьте текущие значения и повторите правку.");
        }
        return "redirect:/organizer/competitions/" + id + "/edit";
    }
}
