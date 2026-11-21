package com.example.sport;

import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.ui.Model;
import org.springframework.web.server.ResponseStatusException;

final class MonthlyCalendar {
    private static final YearMonth FIRST = YearMonth.of(1900, 1);
    private static final YearMonth LAST = YearMonth.of(9999, 12);
    private static final DateTimeFormatter LABEL = DateTimeFormatter.ofPattern("LLLL uuuu", Locale.forLanguageTag("ru"));

    private MonthlyCalendar() {}

    static YearMonth select(YearMonth requested, ZoneId zone) {
        YearMonth month = requested == null ? YearMonth.now(zone) : requested;
        if (month.isBefore(FIRST) || month.isAfter(LAST)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return month;
    }

    static String view(Model model, YearMonth month, Map<Integer, String> byDay, String title, String path) {
        model.addAttribute("month", month);
        model.addAttribute("monthLabel", month.format(LABEL));
        model.addAttribute("previous", month.equals(FIRST) ? null : month.minusMonths(1));
        model.addAttribute("next", month.equals(LAST) ? null : month.plusMonths(1));
        model.addAttribute("offset", month.atDay(1).getDayOfWeek().getValue() - 1);
        model.addAttribute("byDay", byDay);
        model.addAttribute("calendarTitle", title);
        model.addAttribute("calendarPath", path);
        return "activity-calendar";
    }
}
