package com.example.sport;

import java.time.ZoneId;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
class AccessJournalController {
    private final AccessJournal journal;

    AccessJournalController(AccessJournal journal) {
        this.journal = journal;
    }

    @GetMapping("/admin/access-journal")
    String journal(Model model, @RequestParam(defaultValue = "") String q,
                   @RequestParam(required = false) AccessJournal.Permission permission,
                   @RequestParam(defaultValue = "1") int page) {
        int selectedPage = Math.max(1, page);
        var changes = journal.changes(q, permission, (selectedPage - 1L) * 50);
        model.addAttribute("changes", changes.stream().limit(50).toList());
        model.addAttribute("hasNext", changes.size() > 50 && selectedPage < Integer.MAX_VALUE);
        model.addAttribute("page", selectedPage);
        model.addAttribute("query", q);
        model.addAttribute("selectedPermission", permission);
        model.addAttribute("permissions", AccessJournal.Permission.values());
        model.addAttribute("minsk", ZoneId.of("Europe/Minsk"));
        return "access-journal";
    }
}
