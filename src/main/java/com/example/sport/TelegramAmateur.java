package com.example.sport;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;
import org.springframework.stereotype.Service;
import com.example.sport.TelegramClient.Reply;
import static com.example.sport.TelegramClient.button;

@Service
class TelegramAmateur {
    private static final ZoneId MINSK = ZoneId.of("Europe/Minsk");
    private final FacilityVisits visits;
    private final Competitions competitions;
    private final DiscountBonuses discounts;
    private final Gamification game;
    private final AccountRepository accounts;
    private record Purchase(long offer, String token) {}
    private final Map<Long, Purchase> pending = new ConcurrentHashMap<>();

    TelegramAmateur(FacilityVisits visits, Competitions competitions, DiscountBonuses discounts,
                    Gamification game, AccountRepository accounts) {
        this.visits = visits;
        this.competitions = competitions;
        this.discounts = discounts;
        this.game = game;
        this.accounts = accounts;
    }

    Reply points(long id) {
        var points = visits.points(id, LocalDate.now(MINSK));
        var next = points.next();
        return Reply.of("Баланс: " + points.balance() + (next == null ? "" :
            "\nСгорят " + next.expiresOn() + ": " + next.points()));
    }

    Reply activity(long id) {
        var today = LocalDate.now(MINSK);
        var text = new StringBuilder("Посещения за последний месяц:");
        var rows = visits.history(id, today.minusMonths(1), today, false, false);
        if (rows.isEmpty()) text.append(" нет.");
        rows.forEach(v -> text.append("\n").append(v.entryDate()).append(" · ").append(v.facility()));
        return Reply.of(text.toString());
    }

    Reply bonuses(long id) {
        var today = LocalDate.now(MINSK);
        var text = new StringBuilder("Мои скидки:");
        discounts.userBonuses(id).forEach(b -> text.append("\n").append(b.facility()).append(" · ")
            .append(b.discountPercent()).append("% до ").append(b.expiresOn()).append(" · ").append(b.status(today)));
        visits.assignedDiscounts(id).forEach(b -> text.append("\n").append(b.facility()).append(" · ")
            .append(b.discountPercent()).append("% до ").append(b.expiresOn()));
        return Reply.of(text.append("\nКаталог скидок: /catalog").toString());
    }

    Reply catalog() {
        var cities = discounts.catalogCities();
        var rows = IntStream.range(-1, cities.size()).mapToObj(i ->
            List.of(button(i < 0 ? "Все города" : cities.get(i), "city:" + i))).toList();
        return new Reply("Выбери город:", rows);
    }

    Reply city(int index) {
        var cities = discounts.catalogCities();
        if (index < -1 || index >= cities.size()) return catalog();
        var offers = discounts.catalog(index == -1 ? "" : cities.get(index));
        if (offers.isEmpty()) return Reply.of("Скидок пока нет. /catalog");
        return new Reply("Выбери скидку:", offers.stream().map(o ->
            List.of(button(label(o), "buy:" + o.id()))).toList());
    }

    private String label(DiscountBonuses.Offer o) {
        return o.facility() + " · " + o.discountPercent() + "% · " + o.cost() + " балл.";
    }

    Reply confirm(long id, long offer) {
        var item = discounts.catalog("").stream().filter(o -> o.id() == offer).findFirst().orElse(null);
        if (item == null) return Reply.of("Скидка недоступна. /catalog");
        var purchase = new Purchase(offer, UUID.randomUUID().toString());
        pending.put(id, purchase);
        return new Reply(label(item) + "\nСрок действия в днях: " + item.validDays() + ". Купить?",
            List.of(List.of(button("Купить", "buyok:" + purchase.token()), button("Отмена", "cancel"))));
    }

    void cancel(long id) { pending.remove(id); }

    Reply buy(long id, String token) {
        var purchase = pending.get(id);
        if (purchase == null || !purchase.token().equals(token) || !pending.remove(id, purchase))
            return Reply.of("Кнопка устарела. /catalog");
        return Reply.of(switch (discounts.buy(purchase.offer(), id, LocalDate.now(MINSK))) {
            case PURCHASED -> "Скидка куплена. /bonuses";
            case INSUFFICIENT -> "Не хватает баллов. /points";
            case UNAVAILABLE -> "Скидка недоступна. /catalog";
        });
    }

    Reply competitions(long id, String order) {
        var rows = competitions.results(id);
        if (rows.isEmpty()) return Reply.of("Результатов пока нет.");
        var text = new StringBuilder("Мои результаты:");
        rows.stream().sorted(order.equals("place") ? Comparator.comparingInt(Competitions.SportResult::place)
            : Comparator.comparing(Competitions.SportResult::heldOn).reversed()).forEach(r ->
            text.append("\n").append(r.heldOn()).append(" · ").append(r.name()).append(" · место ")
                .append(r.place()).append(" · ").append(r.result()));
        return new Reply(text.toString(), List.of(List.of(button("По месту", "comp:place"), button("По дате", "comp:date"))));
    }

    Reply profile(long id) {
        var account = accounts.findById(id).orElseThrow();
        var text = new StringBuilder(account.fullName()).append("\n").append(account.email())
            .append("\nСоревнований: ").append(competitions.results(id).size());
        visits.subscriptions(id).forEach(s -> text.append("\n").append(s.facility())
            .append(" · осталось занятий: ").append(s.remainingVisits()));
        return Reply.of(text.toString());
    }

    Reply achievements(long id) {
        var summary = game.summary(id);
        var text = new StringBuilder("Посещений: ").append(summary.totalVisits());
        summary.badges().forEach(b -> text.append(b.earned() ? "\n✅ " : "\n▫️ ").append(b.title())
            .append(" · ").append(b.current()).append("/").append(b.target()));
        return Reply.of(text.toString());
    }

    TelegramClient.Reply calendar(long accountId, String month) {
        if (month != null && !month.matches("[0-9]{4}-(0[1-9]|1[0-2])")) return Reply.of("Выбери месяц заново. /calendar");
        var ym = (month == null || month.isBlank()) ? YearMonth.now(MINSK) : YearMonth.parse(month);
        var results = competitions.results(accountId).stream()
            .filter(r -> YearMonth.from(r.heldOn()).equals(ym)).toList();
        var text = new StringBuilder("📅 " + ym.getMonthValue() + "." + ym.getYear() + ":");
        if (results.isEmpty()) text.append("\nсоревнований нет.");
        results.forEach(r -> text.append("\n").append(r.heldOn().getDayOfMonth())
            .append(" — ").append(r.name()).append(" (").append(r.sport()).append(")"));
        var keyboard = List.of(List.of(
            TelegramClient.button("⬅️ " + ym.minusMonths(1), "cal:" + ym.minusMonths(1)),
            TelegramClient.button(ym.plusMonths(1) + " ➡️", "cal:" + ym.plusMonths(1))));
        return new TelegramClient.Reply(text.toString(), keyboard);
    }
}
