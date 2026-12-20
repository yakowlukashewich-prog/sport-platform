package com.example.sport;

import java.math.BigDecimal;
import java.security.Principal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.stereotype.Service;

@Service
class TelegramAdmin implements TelegramDialog {
    private static final ZoneId MINSK = ZoneId.of("Europe/Minsk");
    private final FacilityVisits visits;
    private final Competitions competitions;
    private final AccountRepository accounts;
    private final AccessJournal journal;
    private final ProfileDirectory directory;
    private final JdbcClient jdbc;
    private final Map<Long, Draft> drafts = new ConcurrentHashMap<>();

    TelegramAdmin(FacilityVisits visits, Competitions competitions, AccountRepository accounts,
                  AccessJournal journal, ProfileDirectory directory, JdbcClient jdbc) {
        this.visits = visits;
        this.competitions = competitions;
        this.accounts = accounts;
        this.journal = journal;
        this.directory = directory;
        this.jdbc = jdbc;
    }

    private static final class Draft {
        String kind;
        String name;
        String city;
        int step = 1;
    }

    private Principal principal(long adminId) {
        var admin = accounts.findById(adminId).orElseThrow();
        if (!"ADMIN".equals(admin.role())) throw new org.springframework.security.access.AccessDeniedException("Только администратор");
        var user = new SecurityConfiguration.SignedInAccount(admin);
        return UsernamePasswordAuthenticationToken.authenticated(user, null, user.getAuthorities());
    }

    boolean awaitingLocation(long id) {
        var draft = drafts.get(id);
        return draft != null && draft.kind.equals("facility") && draft.step == 3;
    }

    TelegramClient.Reply startFacility(long adminId) {
        var draft = new Draft();
        draft.kind = "facility";
        drafts.put(adminId, draft);
        return TelegramClient.Reply.of("🏢 Название нового ФОК? Отмена: /cancel");
    }

    TelegramClient.Reply startOrganization(long adminId) {
        var draft = new Draft();
        draft.kind = "organization";
        drafts.put(adminId, draft);
        return TelegramClient.Reply.of("🏛 Название спортивной организации? Отмена: /cancel");
    }

    TelegramClient.Reply startSearch(long adminId) {
        var draft = new Draft();
        draft.kind = "search";
        drafts.put(adminId, draft);
        return TelegramClient.Reply.of("🔎 Введи имя или часть фамилии. Отмена: /cancel");
    }

    @Override
    public boolean inProgress(long adminId) { return drafts.containsKey(adminId); }

    @Override
    public void cancel(long adminId) { drafts.remove(adminId); }

    @Override
    public TelegramClient.Reply accept(long adminId, String text) {
        var draft = drafts.get(adminId);
        if (draft == null) return TelegramClient.Reply.of("Нет активного действия. /help");
        String input = text.strip();
        if (draft.kind.equals("search")) {
            drafts.remove(adminId);
            return search(input);
        }
        if (draft.kind.equals("organization")) {
            if (input.isEmpty() || input.length() > 150) return TelegramClient.Reply.of("Название: от 1 до 150 символов.");
            drafts.remove(adminId);
            return TelegramClient.Reply.of(competitions.createOrganization(input)
                ? "✅ Организация «" + input + "» создана. Назначь организатора: /finduser"
                : "ℹ️ Организация с таким названием уже существует.");
        }
        switch (draft.step) {
            case 1 -> {
                if (input.isEmpty() || input.length() > 150) return TelegramClient.Reply.of("Название: от 1 до 150 символов.");
                draft.name = input;
                draft.step = 2;
                return TelegramClient.Reply.of("🏙 Город? Или «-», чтобы пропустить.");
            }
            case 2 -> {
                if (input.length() > 100) return TelegramClient.Reply.of("Город: до 100 символов.");
                draft.city = input.equals("-") ? null : input;
                draft.step = 3;
                return TelegramClient.Reply.of("📍 Пришли геолокацию (скрепка → Геопозиция), "
                    + "или «широта,долгота», или «-», чтобы пропустить.");
            }
            default -> {
                BigDecimal latitude = null;
                BigDecimal longitude = null;
                if (!input.equals("-")) {
                    var parts = input.replace(" ", "").split(",", -1);
                    if (parts.length != 2) return TelegramClient.Reply.of("Нужно «широта,долгота» или «-».");
                    if (!input.matches("[+0-9.,\\s-]{1,60}"))
                        return TelegramClient.Reply.of("Пример координат: 53.9025,27.5614");
                    try {
                        latitude = new BigDecimal(parts[0]);
                        longitude = new BigDecimal(parts[1]);
                    } catch (NumberFormatException e) {
                        return TelegramClient.Reply.of("Координаты должны быть числами. Пример: 53.9025,27.5614");
                    }
                    if (latitude.abs().compareTo(new BigDecimal("85.051128")) > 0
                            || longitude.abs().compareTo(new BigDecimal("180")) > 0) {
                        return TelegramClient.Reply.of("Координаты вне допустимого диапазона.");
                    }
                }
                drafts.remove(adminId);
                boolean created = visits.createFacility(draft.name, latitude, longitude, draft.city);
                return TelegramClient.Reply.of(created
                    ? "✅ ФОК «" + draft.name + "» создан" + (draft.city == null ? "." : " (" + draft.city + ").")
                        + "\nНазначь сотрудника: /finduser"
                    : "ℹ️ ФОК с таким названием уже существует.");
            }
        }
    }

    TelegramClient.Reply search(String query) {
        if (query.isBlank()) return TelegramClient.Reply.of("Пустой запрос. /finduser");
        var people = directory.search(query.strip().toLowerCase(java.util.Locale.ROOT), false).stream().limit(10).toList();
        if (people.isEmpty()) return TelegramClient.Reply.of("Никого не найдено. /finduser");
        var keyboard = new ArrayList<List<Map<String, String>>>();
        people.forEach(p -> keyboard.add(List.of(TelegramClient.button("👤 " + p.fullName() + " №" + p.id(), "usr:" + p.id()))));
        return new TelegramClient.Reply("Найдено (первые 10):", keyboard);
    }


    TelegramClient.Reply userCard(long userId) {
        var person = accounts.findById(userId).orElse(null);
        if (person == null) return TelegramClient.Reply.of("Пользователь не найден. /finduser");
        var facilityIds = visits.directFacilityIds(userId);
        var organizationIds = competitions.directOrganizationIds(userId);
        var facilityNames = visits.facilities().stream().filter(f -> facilityIds.contains(f.id()))
            .map(FacilityVisits.Facility::name).toList();
        var organizationNames = competitions.organizations().stream().filter(o -> organizationIds.contains(o.id()))
            .map(Competitions.Organization::name).toList();
        boolean observer = directory.isDirectObserver(userId);
        var text = "👤 " + person.fullName() + "\n" + person.email()
            + "\nРоль: " + person.role()
            + "\nСотрудник ФОК: " + (facilityNames.isEmpty() ? "нет" : String.join(", ", facilityNames))
            + "\nОрганизатор: " + (organizationNames.isEmpty() ? "нет" : String.join(", ", organizationNames))
            + "\nНаблюдатель: " + (observer ? "да" : "нет");
        var keyboard = List.of(
            List.of(TelegramClient.button("🏢 Сотрудник ФОК", "uaf:" + userId),
                    TelegramClient.button("🏅 Организатор", "uao:" + userId)),
            List.of(TelegramClient.button(observer ? "👁 Снять наблюдателя" : "👁 Дать наблюдателя", "uobs:" + userId + ":" + !observer)));
        return new TelegramClient.Reply(text, keyboard);
    }

    TelegramClient.Reply facilityMenu(long userId) {
        var assigned = visits.directFacilityIds(userId);
        var keyboard = new ArrayList<List<Map<String, String>>>();
        visits.facilities().forEach(f -> keyboard.add(List.of(TelegramClient.button(
            (assigned.contains(f.id()) ? "✅ " : "➕ ") + f.name(), "asfac:" + userId + ":" + f.id() + ":" + !assigned.contains(f.id())))));
        if (keyboard.isEmpty()) return TelegramClient.Reply.of("Сначала создай ФОК: /addfacility");
        return new TelegramClient.Reply("Назначения сотрудника ФОК (➕ выдать, ✅ отозвать):", keyboard);
    }

    TelegramClient.Reply organizationMenu(long userId) {
        var assigned = competitions.directOrganizationIds(userId);
        var keyboard = new ArrayList<List<Map<String, String>>>();
        competitions.organizations().forEach(o -> keyboard.add(List.of(TelegramClient.button(
            (assigned.contains(o.id()) ? "✅ " : "➕ ") + o.name(), "asorg:" + userId + ":" + o.id() + ":" + !assigned.contains(o.id())))));
        if (keyboard.isEmpty()) return TelegramClient.Reply.of("Сначала создай организацию: /addorg");
        return new TelegramClient.Reply("Назначения организатора (➕ выдать, ✅ отозвать):", keyboard);
    }

    TelegramClient.Reply assignFacility(long adminId, long userId, long facilityId, boolean enable) {
        boolean applied = journal.change(principal(adminId), userId, AccessJournal.Permission.FACILITY, facilityId, enable);
        if (!applied) return TelegramClient.Reply.of("⛔ Не удалось изменить назначение.");
        return TelegramClient.Reply.of(enable ? "✅ Доступ сотрудника ФОК открыт." : "ℹ️ Доступ сотрудника ФОК отозван.");
    }

    TelegramClient.Reply assignOrganization(long adminId, long userId, long organizationId, boolean enable) {
        boolean applied = journal.change(principal(adminId), userId, AccessJournal.Permission.ORGANIZATION, organizationId, enable);
        if (!applied) return TelegramClient.Reply.of("⛔ Не удалось изменить назначение.");
        return TelegramClient.Reply.of(enable ? "✅ Доступ организатора открыт." : "ℹ️ Доступ организатора отозван.");
    }

    TelegramClient.Reply setObserver(long adminId, long userId, boolean enable) {
        boolean applied = journal.change(principal(adminId), userId, AccessJournal.Permission.OBSERVER, null, enable);
        if (!applied) return TelegramClient.Reply.of("⛔ Не удалось изменить статус наблюдателя.");
        return TelegramClient.Reply.of(enable ? "👁 Наблюдатель включён." : "ℹ️ Наблюдатель выключен.");
    }

    TelegramClient.Reply stats() {
        var today = LocalDate.now(MINSK);
        long users = jdbc.sql("SELECT COUNT(*) FROM accounts").query(Long.class).single();
        long facilities = jdbc.sql("SELECT COUNT(*) FROM facilities").query(Long.class).single();
        long organizations = jdbc.sql("SELECT COUNT(*) FROM sport_organizations").query(Long.class).single();
        long events = jdbc.sql("SELECT COUNT(*) FROM competitions").query(Long.class).single();
        long visitsToday = jdbc.sql("SELECT COUNT(*) FROM facility_visits WHERE visited_on = :today")
            .param("today", today).query(Long.class).single();
        long points = jdbc.sql("SELECT COALESCE(SUM(points), 0) FROM point_credits").query(Long.class).single();
        return TelegramClient.Reply.of("📊 Платформа\n\nПользователей: " + users
            + "\nФОК: " + facilities + "\nОрганизаций: " + organizations
            + "\nСоревнований: " + events + "\nПосещений сегодня: " + visitsToday
            + "\nНачислено баллов всего: " + points);
    }
}
