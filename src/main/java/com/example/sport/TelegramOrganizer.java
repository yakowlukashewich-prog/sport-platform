package com.example.sport;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;

@Service
class TelegramOrganizer implements TelegramDialog {
    private static final ZoneId MINSK = ZoneId.of("Europe/Minsk");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM.uuuu").withResolverStyle(java.time.format.ResolverStyle.STRICT);
    private static final String FORMAT = """
        Отправь результаты блоком, по строке на участника:
        ФИО; результат; место; разряд

        Пример:
        Анна Иванова; 100 м вольным стилем — 1:08,42; 2
        Иван Петров; 100 м вольным стилем — 1:10,15; 4; Второй разряд

        Разряд можно не указывать. Отмена: /cancel""";

    private final Competitions competitions;
    private final AccountRepository accounts;
    private final Map<Long, Draft> drafts = new ConcurrentHashMap<>();

    TelegramOrganizer(Competitions competitions, AccountRepository accounts) {
        this.competitions = competitions;
        this.accounts = accounts;
    }

    private static final class Draft {
        long organizationId;
        String organizationName;
        final UUID token = UUID.randomUUID();
        String sport;
        String name;
        String venue;
        LocalDate heldOn;
        List<Competitions.Submission> submissions = List.of();
        String summary = "";
        int step = 1;
    }

    TelegramClient.Reply start(long accountId) {
        var organizations = competitions.assignedOrganizations(accountId);
        if (organizations.isEmpty()) return TelegramClient.Reply.of("Ты не организатор ни одной организации.");
        var keyboard = new ArrayList<List<Map<String, String>>>();
        organizations.forEach(o -> keyboard.add(List.of(TelegramClient.button("🏛 " + o.name(), "norg:" + o.id()))));
        return new TelegramClient.Reply("Новое соревнование. Выбери организацию:", keyboard);
    }

    TelegramClient.Reply chooseOrg(long accountId, long organizationId) {
        var organization = competitions.assignedOrganizations(accountId).stream()
            .filter(o -> o.id() == organizationId).findFirst().orElse(null);
        if (organization == null) return TelegramClient.Reply.of("Нет доступа к этой организации.");
        var draft = new Draft();
        draft.organizationId = organizationId;
        draft.organizationName = organization.name();
        drafts.put(accountId, draft);
        return TelegramClient.Reply.of("🏊 Вид спорта? (например: Плавание). Отмена: /cancel");
    }

    @Override
    public boolean inProgress(long accountId) { return drafts.containsKey(accountId); }

    @Override
    public void cancel(long accountId) { drafts.remove(accountId); }

    @Override
    public TelegramClient.Reply accept(long accountId, String text) {
        var draft = drafts.get(accountId);
        if (draft == null) return TelegramClient.Reply.of("Нет черновика. /newcompetition");
        String input = text.strip();
        switch (draft.step) {
            case 1 -> {
                if (input.isEmpty() || input.length() > 100) return TelegramClient.Reply.of("Вид спорта: от 1 до 100 символов.");
                draft.sport = input;
                draft.step = 2;
                return TelegramClient.Reply.of("🏅 Название соревнования?");
            }
            case 2 -> {
                if (input.isEmpty() || input.length() > 150) return TelegramClient.Reply.of("Название: от 1 до 150 символов.");
                draft.name = input;
                draft.step = 3;
                return TelegramClient.Reply.of("📍 Место проведения? (например: Бассейн «Олимп»)");
            }
            case 3 -> {
                if (input.isEmpty() || input.length() > 150) return TelegramClient.Reply.of("Место: от 1 до 150 символов.");
                draft.venue = input;
                draft.step = 4;
                return TelegramClient.Reply.of("📅 Дата проведения? «сегодня» или ДД.ММ.ГГГГ.");
            }
            case 4 -> {
                LocalDate date;
                if (input.equalsIgnoreCase("сегодня")) date = LocalDate.now(MINSK);
                else {
                    try { date = LocalDate.parse(input, DAY); }
                    catch (Exception e) { return TelegramClient.Reply.of("Не понял дату. «сегодня» или ДД.ММ.ГГГГ."); }
                }
                if (date.getYear() < 1900 || date.isAfter(LocalDate.now(MINSK)))
                    return TelegramClient.Reply.of("Укажи дату с 01.01.1900 по сегодняшний день.");
                draft.heldOn = date;
                draft.step = 5;
                return TelegramClient.Reply.of(FORMAT);
            }
            case 5 -> {
                String error = parseResults(draft, input);
                if (error != null) return TelegramClient.Reply.of(error);
                draft.step = 6;
                var keyboard = List.of(List.of(
                    TelegramClient.button("✅ Опубликовать", "nok:" + draft.token),
                    TelegramClient.button("Отмена", "cancel")));
                return new TelegramClient.Reply("Опубликовать протокол?\n\n" + draft.organizationName
                    + "\n" + draft.sport + " · " + draft.name + "\n" + draft.venue + " · " + DAY.format(draft.heldOn)
                    + "\n\nУчастники:" + draft.summary
                    + "\n\nКаждому участнику будет начислен 1 балл.", keyboard);
            }
            default -> {
                return TelegramClient.Reply.of("Нажми «Опубликовать» или /cancel.");
            }
        }
    }

    private String parseResults(Draft draft, String text) {
        var submissions = new ArrayList<Competitions.Submission>();
        var summary = new StringBuilder();
        var errors = new ArrayList<String>();
        var seen = new java.util.HashSet<Long>();
        int line = 0;
        for (String row : text.split("\\R")) {
            if (row.isBlank()) continue;
            if (++line > CompetitionCsv.MAX_ROWS) return "Допустимо не более " + CompetitionCsv.MAX_ROWS + " участников.";
            var fields = row.split(";", -1);
            if (fields.length < 3 || fields.length > 4) {
                errors.add("Строка " + line + ": нужно «ФИО; результат; место».");
                continue;
            }
            String email = SecurityConfiguration.normalizeEmail(fields[0].strip());
            var account = accounts.resolveParticipant(email).orElse(null);
            if (account == null) {
                errors.add("Строка " + line + ": запись " + email + " не найдена.");
                continue;
            }
            String result = fields[1].strip();
            if (result.isEmpty() || result.length() > 150) {
                errors.add("Строка " + line + ": результат от 1 до 150 символов.");
                continue;
            }
            int place;
            try { place = Integer.parseInt(fields[2].strip()); }
            catch (NumberFormatException e) { errors.add("Строка " + line + ": место должно быть числом."); continue; }
            if (place < 1) { errors.add("Строка " + line + ": место должно быть ≥ 1."); continue; }
            String distinction = fields.length > 3 ? fields[3].strip() : "";
            if (!seen.add(account.id()) || distinction.length() > 100) {
                errors.add("Строка " + line + ": участники не должны повторяться, разряд до 100 символов.");
                continue;
            }
            submissions.add(new Competitions.Submission(account.id(), result, place, distinction));
            summary.append("\n").append(place).append(". ").append(account.fullName()).append(" · ").append(result);
            if (!distinction.isEmpty()) summary.append(" · ").append(distinction);
        }
        if (!errors.isEmpty()) {
            return String.join("\n", errors) + "\n\nИсправь и отправь блок заново. Отмена: /cancel";
        }
        if (submissions.isEmpty()) return "Нужна хотя бы одна строка результата.";
        draft.submissions = List.copyOf(submissions);
        draft.summary = summary.toString();
        return null;
    }

    TelegramClient.Reply confirm(long accountId, String token) {
        var draft = drafts.get(accountId);
        if (draft == null || draft.step != 6 || !draft.token.toString().equals(token) || !drafts.remove(accountId, draft)) return TelegramClient.Reply.of("Нет черновика для публикации. /newcompetition");
        if (competitions.publishedSubmission(draft.organizationId, accountId, draft.token).isPresent()) {
            return TelegramClient.Reply.of("ℹ️ Это соревнование уже опубликовано.");
        }
        var published = competitions.publish(draft.organizationId, accountId, draft.token, draft.sport, draft.name,
            draft.venue, draft.heldOn, LocalDate.now(MINSK), draft.submissions);
        if (published.isEmpty()) return TelegramClient.Reply.of("⛔ Нет доступа к организации.");
        return TelegramClient.Reply.of("✅ Опубликовано: " + draft.name
            + "\nУчастников: " + draft.submissions.size() + ", каждому начислен 1 балл."
            + "\nПротокол: /events");
    }
}
