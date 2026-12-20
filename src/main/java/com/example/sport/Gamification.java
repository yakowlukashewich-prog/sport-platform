package com.example.sport;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
class Gamification {
    private static final ZoneId MINSK = ZoneId.of("Europe/Minsk");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM");
    private static final DateTimeFormatter DAY_YEAR = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MM.yy");

    private final JdbcClient jdbc;
    private final Competitions competitions;
    private final FacilityVisits visits;

    Gamification(JdbcClient jdbc, Competitions competitions, FacilityVisits visits) {
        this.jdbc = jdbc;
        this.competitions = competitions;
        this.visits = visits;
    }

    record Badge(String icon, String title, String description, long current, long target) {
        public boolean earned() { return current >= target; }
        public int percent() { return (int) Math.min(100, Math.round(current * 100.0 / target)); }
    }

    record HeatCell(String label, int count, int level, boolean future) {}

    record CreditRow(LocalDate awardedOn, int points) {}

    record Summary(long totalVisits, long streak, long bestStreak, long earnedPoints, long balance,
                   List<Badge> badges, Badge nextGoal, List<HeatCell> heatmap,
                   List<String> weekLabels, List<Integer> weekCounts,
                   List<String> monthLabels, List<Long> monthPoints) {}

    Summary summary(long account) {
        LocalDate today = LocalDate.now(MINSK);
        var dates = jdbc.sql("SELECT visited_on FROM facility_visits WHERE visitor_id = :account ORDER BY visited_on")
            .param("account", account).query(LocalDate.class).list();
        long earnedPoints = jdbc.sql("SELECT COALESCE(SUM(points), 0) FROM point_credits WHERE account_id = :account")
            .param("account", account).query(Long.class).single();
        var results = competitions.results(account);
        long podiums = results.stream().filter(r -> r.place() <= 3).count();
        long golds = results.stream().filter(r -> r.place() == 1).count();

        var mondays = dates.stream().map(d -> d.with(DayOfWeek.MONDAY))
            .collect(Collectors.toCollection(TreeSet::new));
        long streak = streak(mondays, today.with(DayOfWeek.MONDAY));
        long best = bestStreak(mondays);

        var badges = List.of(
            new Badge("🏁", "Первый шаг", "Первое посещение ФОК", dates.size(), 1),
            new Badge("💪", "10 посещений", "10 тренировок в ФОК", dates.size(), 10),
            new Badge("🔥", "50 посещений", "50 тренировок в ФОК", dates.size(), 50),
            new Badge("💯", "100 посещений", "100 тренировок в ФОК", dates.size(), 100),
            new Badge("📅", "Серия 4 недели", "4 недели подряд с тренировками", best, 4),
            new Badge("⚡", "Серия 8 недель", "8 недель подряд с тренировками", best, 8),
            new Badge("🏆", "Серия 12 недель", "12 недель подряд с тренировками", best, 12),
            new Badge("🎽", "Дебют", "Первое соревнование", results.size(), 1),
            new Badge("🥉", "Пьедестал", "Призовое место (1–3)", podiums, 1),
            new Badge("🥇", "Золото", "Первое место", golds, 1),
            new Badge("🪙", "Копилка", "10 заработанных баллов", earnedPoints, 10)
        );
        Badge nextGoal = badges.stream().filter(badge -> !badge.earned())
            .max(Comparator.comparingInt(Badge::percent)).orElse(null);

        // Heatmap: 53 недели, столбцы — недели, строки — дни.
        LocalDate start = today.with(DayOfWeek.MONDAY).minusWeeks(52);
        var counts = dates.stream().filter(d -> !d.isBefore(start))
            .collect(Collectors.groupingBy(d -> d, Collectors.counting()));
        var heatmap = new ArrayList<HeatCell>();
        for (LocalDate d = start; !d.isAfter(today.with(DayOfWeek.SUNDAY)); d = d.plusDays(1)) {
            int count = counts.getOrDefault(d, 0L).intValue();
            heatmap.add(new HeatCell(DAY_YEAR.format(d), count, Math.min(3, count), d.isAfter(today)));
        }

        var weekLabels = new ArrayList<String>();
        var weekCounts = new ArrayList<Integer>();
        for (int i = 11; i >= 0; i--) {
            LocalDate monday = today.with(DayOfWeek.MONDAY).minusWeeks(i);
            LocalDate sunday = monday.plusDays(6);
            weekLabels.add(DAY.format(monday));
            weekCounts.add((int) dates.stream().filter(d -> !d.isBefore(monday) && !d.isAfter(sunday)).count());
        }

        var creditRows = jdbc.sql("SELECT awarded_on, points FROM point_credits WHERE account_id = :account")
            .param("account", account).query(CreditRow.class).list();
        var monthLabels = new ArrayList<String>();
        var monthPoints = new ArrayList<Long>();
        for (int i = 11; i >= 0; i--) {
            YearMonth month = YearMonth.from(today).minusMonths(i);
            monthLabels.add(month.format(MONTH));
            monthPoints.add(creditRows.stream().filter(c -> YearMonth.from(c.awardedOn()).equals(month))
                .mapToLong(CreditRow::points).sum());
        }

        return new Summary(dates.size(), streak, best, earnedPoints, visits.points(account, today).balance(),
            badges, nextGoal, heatmap, weekLabels, weekCounts, monthLabels, monthPoints);
    }

    private long streak(TreeSet<LocalDate> mondays, LocalDate thisMonday) {
        LocalDate week = mondays.contains(thisMonday) ? thisMonday : thisMonday.minusWeeks(1);
        long count = 0;
        while (mondays.contains(week)) {
            count++;
            week = week.minusWeeks(1);
        }
        return count;
    }

    private long bestStreak(TreeSet<LocalDate> mondays) {
        long best = 0;
        long run = 0;
        LocalDate previous = null;
        for (LocalDate monday : mondays) {
            run = previous != null && previous.plusWeeks(1).equals(monday) ? run + 1 : 1;
            best = Math.max(best, run);
            previous = monday;
        }
        return best;
    }
}
