package com.example.sport;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = {"sport.telegram.enabled", "sport.telegram.polling"}, havingValue = "true")
class TelegramBot {
    private static final Logger log = LoggerFactory.getLogger(TelegramBot.class);
    private static final String NOT_LINKED =
        "Аккаунт не привязан. Создай новый: /register. Или привяжи существующий: сайт → Настройки → Telegram.";
    private static final String ADMIN_ONLY = "⛔ Команда только для администратора.";
    private static final String HELP = """
        🏅 Мой спорт
        /points /activity /bonuses /catalog /competitions /profile /achievements /calendar

        🏟 Сотрудник ФОК
        /visit /visitors /qr /redeem

        🏆 Организатор
        /events /newcompetition

        ⚙️ Администратор
        /addfacility /addorg /finduser /stats

        👤 Мой аккаунт
        /register /me /cancel /help

        🔗 Для привязки открой на сайте Настройки → Telegram.""";

    private final TelegramClient client;
    private final TelegramTickets tickets;
    private final TelegramRegistration registration;
    private final TelegramAmateur amateur;
    private final TelegramStaff staff;
    private final TelegramOrganizer organizer;
    private final TelegramAdmin admin;
    private final List<TelegramDialog> dialogs;
    private final AccountRepository accounts;
    private final FacilityVisits visits;
    private volatile boolean running = true;
    private Thread worker;

    TelegramBot(TelegramClient client, TelegramTickets tickets, TelegramRegistration registration,
                TelegramAmateur amateur, TelegramStaff staff, TelegramOrganizer organizer, TelegramAdmin admin,
                List<TelegramDialog> dialogs, AccountRepository accounts, FacilityVisits visits) {
        this.client = client;
        this.tickets = tickets;
        this.registration = registration;
        this.amateur = amateur;
        this.staff = staff;
        this.organizer = organizer;
        this.admin = admin;
        this.dialogs = dialogs;
        this.accounts = accounts;
        this.visits = visits;
    }

    @PostConstruct
    void start() {
        try { client.setMyCommands(); } catch (Exception e) { log.warn("Меню команд: {}", e.getClass().getSimpleName()); }
        worker = new Thread(this::poll, "telegram-polling");
        worker.setDaemon(true);
        worker.start();
        log.info("Telegram-бот запущен (long polling).");
    }

    @PreDestroy
    void stop() { running = false; if (worker != null) worker.interrupt(); }

    private void poll() {
        long offset = 0;
        while (running) {
            try {
                for (var update : client.updates(offset)) {
                    offset = update.id() + 1;
                    try { handle(update); } catch (Exception e) { log.warn("Обновление: {}", e.getClass().getSimpleName()); }
                }
            } catch (Exception exception) {
                if (!running) return;
                log.warn("Telegram polling: {} — повтор через 3 с", exception.getClass().getSimpleName());
                try { Thread.sleep(3000); } catch (InterruptedException i) { Thread.currentThread().interrupt(); return; }
            }
        }
    }

    private void handle(TelegramClient.Update update) {
        if (update.fromId() <= 0 || update.chatId() != update.fromId() || !update.privateChat()) return;
        if (!update.callbackId().isEmpty()) { callback(update); return; }

        String text = update.text().strip();
        if (text.isEmpty()) {
            var operator = accounts.findByTelegramId(update.fromId()).orElse(null);
            if (operator == null || !"ADMIN".equals(operator.role()) || !admin.awaitingLocation(operator.id())
                    || !Double.isFinite(update.latitude()) || !Double.isFinite(update.longitude())) {
                client.send(update.chatId(), "Ожидаю текстовое сообщение. /help");
                return;
            }
            text = java.math.BigDecimal.valueOf(update.latitude()).toPlainString() + ","
                + java.math.BigDecimal.valueOf(update.longitude()).toPlainString();
        }
        var parts = text.split("\\s+", 2);
        String command = parts[0].split("@", 2)[0];
        String payload = parts.length > 1 ? parts[1].strip() : "";

        TelegramClient.Reply reply;
        if (command.equals("/cancel")) {
            cancelAll(update.fromId());
            reply = TelegramClient.Reply.of("Отменено.");
        } else if (command.startsWith("/")) {
            reply = switch (command) {
                case "/start" -> TelegramClient.Reply.of(start(payload, update));
                case "/help" -> TelegramClient.Reply.of(HELP);
                case "/me" -> TelegramClient.Reply.of(me(update.fromId()));
                case "/register" -> TelegramClient.Reply.of(registration.begin(update.fromId()));
                default -> route(command, payload, update.fromId());
            };
        } else {
            var account = accounts.findByTelegramId(update.fromId()).orElse(null);
            if (account == null && registration.inProgress(update.fromId())) {
                String answer = registration.accept(update.fromId(), text);
                reply = answer == null ? null : TelegramClient.Reply.of(answer);
            } else if (account != null) {
                reply = null;
                for (var dialog : dialogs) {
                    if (dialog == admin && !"ADMIN".equals(account.role())) {
                        admin.cancel(account.id());
                        continue;
                    }
                    if (dialog.inProgress(account.id())) { reply = dialog.accept(account.id(), text); break; }
                }
                if (reply == null) reply = TelegramClient.Reply.of("Не понимаю. Команды: /help");
            } else {
                reply = TelegramClient.Reply.of("Не понимаю. Команды: /help");
            }
        }
        if (reply != null) client.send(update.chatId(), reply.text(), reply.keyboard());
    }

    private void cancelAll(long telegramId) {
        registration.cancel(telegramId);
        accounts.findByTelegramId(telegramId).ifPresent(account -> {
            dialogs.forEach(d -> d.cancel(account.id()));
            amateur.cancel(account.id());
        });
    }

    private TelegramClient.Reply route(String command, String payload, long telegramId) {
        var account = accounts.findByTelegramId(telegramId).orElse(null);
        if (account == null) return TelegramClient.Reply.of(NOT_LINKED);
        long id = account.id();
        boolean isAdmin = "ADMIN".equals(account.role());
        if (List.of("/visit", "/redeem", "/newcompetition").contains(command)
                || isAdmin && List.of("/addfacility", "/addorg", "/finduser").contains(command))
            dialogs.forEach(d -> d.cancel(id));
        return switch (command) {
            case "/points" -> amateur.points(id);
            case "/activity" -> amateur.activity(id);
            case "/bonuses" -> amateur.bonuses(id);
            case "/catalog" -> amateur.catalog();
            case "/competitions" -> amateur.competitions(id, "place");
            case "/profile" -> amateur.profile(id);
            case "/achievements" -> amateur.achievements(id);
            case "/calendar" -> amateur.calendar(id, null);
            case "/visit" -> staff.visitFacilities(id, isAdmin);
            case "/visitors" -> staff.visitorsFacilities(id, isAdmin);
            case "/qr" -> staff.qrFacilities(id, isAdmin);
            case "/redeem" -> staff.startRedeem(id);
            case "/events" -> staff.events(id);
            case "/newcompetition" -> organizer.start(id);
            case "/addfacility" -> isAdmin ? admin.startFacility(id) : TelegramClient.Reply.of(ADMIN_ONLY);
            case "/addorg" -> isAdmin ? admin.startOrganization(id) : TelegramClient.Reply.of(ADMIN_ONLY);
            case "/finduser" -> !isAdmin ? TelegramClient.Reply.of(ADMIN_ONLY)
                : payload.isBlank() ? admin.startSearch(id) : admin.search(payload);
            case "/stats" -> isAdmin ? admin.stats() : TelegramClient.Reply.of(ADMIN_ONLY);
            default -> TelegramClient.Reply.of("Не понимаю. Команды: /help");
        };
    }

    private void callback(TelegramClient.Update update) {
        var account = accounts.findByTelegramId(update.fromId()).orElse(null);
        if (account == null) { client.answer(update.callbackId(), "Сначала /register или привязка"); return; }
        long id = account.id();
        boolean isAdmin = "ADMIN".equals(account.role());
        String data = update.data();

        if (data.equals("cancel")) { cancelAll(update.fromId()); client.answer(update.callbackId(), "Отменено"); return; }
        if (data.startsWith("norg:") || data.startsWith("vfac:")) dialogs.forEach(d -> d.cancel(id));
        if (data.startsWith("qr:")) {
            client.answer(update.callbackId(), "");
            try {
                byte[] png = staff.qrPng(id, number(data.substring(3)), isAdmin);
                if (png == null) client.send(update.chatId(), "Не удалось создать QR. Проверь SPORT_PUBLIC_URL и права.");
                else client.sendPhoto(update.chatId(), png, "QR-код входа. Действует до 2 минут.");
            } catch (Exception e) { client.send(update.chatId(), "Ошибка генерации QR."); }
            return;
        }
        if (!isAdmin && (data.startsWith("usr:") || data.startsWith("uaf:") || data.startsWith("uao:")
                || data.startsWith("uobs:") || data.startsWith("asfac:") || data.startsWith("asorg:"))) {
            client.answer(update.callbackId(), "Только для администратора");
            return;
        }

        TelegramClient.Reply reply;
        if (data.startsWith("vok:")) reply = staff.confirmVisit(id, data.substring(4));
        else if (data.startsWith("nok:")) reply = organizer.confirm(id, data.substring(4));
        else if (data.equals("cities")) reply = amateur.catalog();
        else if (data.startsWith("city:")) reply = amateur.city((int) number(data.substring(5)));
        else if (data.startsWith("buy:")) reply = amateur.confirm(id, number(data.substring(4)));
        else if (data.startsWith("buyok:")) reply = amateur.buy(id, data.substring(6));
        else if (data.equals("comp:place")) reply = amateur.competitions(id, "place");
        else if (data.equals("comp:date")) reply = amateur.competitions(id, "date");
        else if (data.startsWith("cal:")) reply = amateur.calendar(id, data.substring(4));
        else if (data.startsWith("vfac:")) reply = staff.startVisit(id, number(data.substring(5)), isAdmin);
        else if (data.startsWith("vis:")) reply = staff.visitors(id, number(data.substring(4)));
        else if (data.startsWith("red:")) reply = staff.redeem(id, number(data.substring(4)));
        else if (data.startsWith("ev:")) reply = staff.event(id, number(data.substring(3)));
        else if (data.startsWith("norg:")) reply = organizer.chooseOrg(id, number(data.substring(5)));
        else if (data.startsWith("usr:")) reply = admin.userCard(number(data.substring(4)));
        else if (data.startsWith("uaf:")) reply = admin.facilityMenu(number(data.substring(4)));
        else if (data.startsWith("uao:")) reply = admin.organizationMenu(number(data.substring(4)));
        else if (isAdmin && data.matches("uobs:[0-9]+:(true|false)")) {
            var parts = data.split(":");
            reply = admin.setObserver(id, number(parts[1]), Boolean.parseBoolean(parts[2]));
        } else if (isAdmin && data.matches("(asfac|asorg):[0-9]+:[0-9]+:(true|false)")) {
            var parts = data.split(":");
            boolean grant = Boolean.parseBoolean(parts[3]);
            reply = parts[0].equals("asfac")
                ? admin.assignFacility(id, number(parts[1]), number(parts[2]), grant)
                : admin.assignOrganization(id, number(parts[1]), number(parts[2]), grant);
        } else reply = TelegramClient.Reply.of("Кнопка устарела. /help");
        client.answer(update.callbackId(), "");
        send(update, reply);
    }

    private void send(TelegramClient.Update update, TelegramClient.Reply reply) {
        client.send(update.chatId(), reply.text(), reply.keyboard());
    }

    private long number(String value) {
        try { return Long.parseLong(value); } catch (NumberFormatException e) { return -1; }
    }

    private String start(String payload, TelegramClient.Update update) {
        if (payload.startsWith("link_")) return tickets.link(payload.substring(5), update.fromId());
        if (payload.startsWith("login_")) return tickets.approveLogin(payload.substring(6), update.fromId());
        return "👋 Привет, " + update.name() + "! Я помогу следить за занятиями и результатами. Выбери команду 👇\n\n" + HELP;
    }

    private String me(long telegramId) {
        var account = accounts.findByTelegramId(telegramId).orElse(null);
        if (account == null) return NOT_LINKED;
        long balance = visits.points(account.id(), LocalDate.now(ZoneId.of("Europe/Minsk"))).balance();
        return account.fullName() + "\nПочта: " + account.email() + "\nБаллов: " + balance;
    }
}
