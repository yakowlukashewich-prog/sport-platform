package com.example.sport;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.qrcode.QRCodeWriter;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import javax.imageio.ImageIO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
class TelegramStaff implements TelegramDialog {
    private static final ZoneId MINSK = ZoneId.of("Europe/Minsk");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM.uuuu").withResolverStyle(java.time.format.ResolverStyle.STRICT);

    private final FacilityVisits visits;
    private final DiscountBonuses bonuses;
    private final FacilityCheckIn checkIn;
    private final Competitions competitions;
    private final AccountRepository accounts;
    private final String publicUrl;

    private record VisitState(long facilityId, String facilityName, long visitorId, String email, LocalDate date, int step, String token) {}
    private final Map<Long, VisitState> visitStates = new ConcurrentHashMap<>();
    private final Set<Long> redeemAwaiting = ConcurrentHashMap.newKeySet();

    TelegramStaff(FacilityVisits visits, DiscountBonuses bonuses, FacilityCheckIn checkIn,
                  Competitions competitions, AccountRepository accounts,
                  @Value("${sport.public-url:}") String publicUrl) {
        this.visits = visits;
        this.bonuses = bonuses;
        this.checkIn = checkIn;
        this.competitions = competitions;
        this.accounts = accounts;
        this.publicUrl = publicUrl.strip();
    }

    private List<FacilityVisits.Facility> facilities(long staffId, boolean admin) {
        return admin ? visits.facilities() : visits.assignedFacilities(staffId);
    }

    private TelegramClient.Reply choose(long staffId, boolean admin, String prompt, String prefix) {
        var list = facilities(staffId, admin);
        if (list.isEmpty()) return TelegramClient.Reply.of("Ты не сотрудник ни одного ФОК.");
        return new TelegramClient.Reply(prompt, list.stream()
            .map(f -> List.of(TelegramClient.button("🏢 " + f.name(), prefix + f.id()))).toList());
    }

    TelegramClient.Reply visitFacilities(long staffId, boolean admin) {
        cancel(staffId);
        return choose(staffId, false, "Записать посещение. Выбери ФОК:", "vfac:");
    }

    TelegramClient.Reply startVisit(long staffId, long facilityId, boolean admin) {
        var facility = visits.assignedFacilities(staffId).stream().filter(f -> f.id() == facilityId).findFirst().orElse(null);
        if (facility == null) return TelegramClient.Reply.of("Нет доступа к этому ФОК.");
        cancel(staffId);
        visitStates.put(staffId, new VisitState(facilityId, facility.name(), -1, null, null, 1, java.util.UUID.randomUUID().toString()));
        return TelegramClient.Reply.of("👤 Отправь ФИО посетителя. Отмена: /cancel");
    }

    @Override
    public boolean inProgress(long staffId) { return visitStates.containsKey(staffId) || redeemAwaiting.contains(staffId); }

    @Override
    public TelegramClient.Reply accept(long staffId, String text) {
        if (redeemAwaiting.remove(staffId)) return redeemList(staffId, text);
        var state = visitStates.get(staffId);
        if (state == null) return TelegramClient.Reply.of("Нет активного действия. /help");
        String input = text.strip();
        if (state.step() == 1) {
            String email = SecurityConfiguration.normalizeEmail(input);
            var visitor = accounts.resolveParticipant(email).orElse(null);
            if (visitor == null) return TelegramClient.Reply.of("Не удалось определить посетителя. Уточни ФИО или добавь № профиля. Попробуй ещё раз или нажми /cancel.");
            visitStates.put(staffId, new VisitState(state.facilityId(), state.facilityName(), visitor.id(), visitor.fullName(), null, 2, state.token()));
            return TelegramClient.Reply.of("📅 Дата? Отправь «сегодня» или ДД.ММ.ГГГГ. Отмена: /cancel");
        }
        if (state.step() == 2) {
            LocalDate date;
            if (input.equalsIgnoreCase("сегодня")) date = LocalDate.now(MINSK);
            else {
                try { date = LocalDate.parse(input, DAY); }
                catch (Exception e) { return TelegramClient.Reply.of("Не понял дату. «сегодня» или ДД.ММ.ГГГГ."); }
            }
            if (date.getYear() < 1900 || date.isAfter(LocalDate.now(MINSK)))
                return TelegramClient.Reply.of("Укажи дату с 01.01.1900 по сегодняшний день.");
            visitStates.put(staffId, new VisitState(state.facilityId(), state.facilityName(), state.visitorId(), state.email(), date, 3, state.token()));
            var keyboard = List.of(List.of(TelegramClient.button("✅ Записать", "vok:" + state.token()), TelegramClient.button("Отмена", "cancel")));
            return new TelegramClient.Reply("Записать посещение?\nФОК: " + state.facilityName()
                + "\nПосетитель: " + state.email() + "\nДата: " + DAY.format(date), keyboard);
        }
        return TelegramClient.Reply.of("Нажми «Записать» или /cancel.");
    }

    TelegramClient.Reply confirmVisit(long staffId, String token) {
        var state = visitStates.get(staffId);
        if (state == null || state.step() != 3 || !state.token().equals(token) || !visitStates.remove(staffId, state)) return TelegramClient.Reply.of("Нет посещения для подтверждения. /visit");
        var result = visits.record(state.facilityId(), staffId, state.visitorId(), state.date(), LocalDate.now(MINSK));
        return switch (result) {
            case RECORDED -> TelegramClient.Reply.of("✅ Посещение записано. Начислен 1 балл.");
            case DUPLICATE -> TelegramClient.Reply.of("ℹ️ Это посещение уже записано (тот же ФОК и день).");
            case FORBIDDEN -> TelegramClient.Reply.of("⛔ Нет доступа к этому ФОК.");
        };
    }

    @Override
    public void cancel(long staffId) { visitStates.remove(staffId); redeemAwaiting.remove(staffId); }

    // ---- /visitors ----
    TelegramClient.Reply visitorsFacilities(long staffId, boolean admin) {
        return choose(staffId, false, "Посетители. Выбери ФОК:", "vis:");
    }

    TelegramClient.Reply visitors(long staffId, long facilityId) {
        var rows = visits.visitors(facilityId, staffId, "");
        if (rows.isEmpty()) return TelegramClient.Reply.of("Посетителей пока нет.");
        var text = new StringBuilder("👥 Посетители (первые 15):");
        rows.stream().limit(15).forEach(v -> {
            text.append("\n").append(v.fullName()).append(" · ").append("№").append(v.id())
                .append(" · ").append(v.visitCount()).append(" посещ.");
            if (v.remainingVisits() != null) text.append(" · ост. ").append(v.remainingVisits());
            if (v.lastVisit() != null) text.append(" · ").append(DAY.format(v.lastVisit()));
        });
        return TelegramClient.Reply.of(text.toString());
    }

    // ---- /qr ----
    TelegramClient.Reply qrFacilities(long staffId, boolean admin) {
        return choose(staffId, admin, "QR-код входа. Выбери ФОК:", "qr:");
    }

    byte[] qrPng(long operatorId, long facilityId, boolean admin) throws Exception {
        if (publicUrl.isBlank()) return null;
        String token = checkIn.code(facilityId, operatorId, admin);
        if (token == null) return null;
        String link = publicUrl.replaceAll("/+$", "") + "/check-in/" + token;
        var matrix = new QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, 340, 340);
        var image = new BufferedImage(340, 340, BufferedImage.TYPE_BYTE_BINARY);
        for (int y = 0; y < 340; y++)
            for (int x = 0; x < 340; x++)
                image.setRGB(x, y, matrix.get(x, y) ? 0xff000000 : 0xffffffff);
        var out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    // ---- /redeem ----
    TelegramClient.Reply startRedeem(long staffId) {
        if (visits.assignedFacilities(staffId).isEmpty()) return TelegramClient.Reply.of("Нет доступа к ФОК.");
        cancel(staffId);
        redeemAwaiting.add(staffId);
        return TelegramClient.Reply.of("👤 Введи ФИО посетителя, чтобы применить его скидку. Отмена: /cancel");
    }

    private TelegramClient.Reply redeemList(long staffId, String email) {
        var visitor = accounts.resolveParticipant(email).orElse(null);
        if (visitor == null) return TelegramClient.Reply.of("Не удалось определить посетителя. Уточни ФИО или добавь № профиля. /redeem");
        var list = bonuses.redeemable(staffId, visitor.id(), LocalDate.now(MINSK));
        if (list.isEmpty()) return TelegramClient.Reply.of("У посетителя нет активных скидок в твоих ФОК.");
        var text = new StringBuilder("Скидки " + visitor.fullName() + ":");
        var keyboard = new ArrayList<List<Map<String, String>>>();
        list.forEach(b -> {
            text.append("\n").append(b.facility()).append(" · ").append(b.discountPercent())
                .append("% до ").append(DAY.format(b.expiresOn()));
            keyboard.add(List.of(TelegramClient.button("Применить: " + b.facility() + " " + b.discountPercent() + "%", "red:" + b.id())));
        });
        return new TelegramClient.Reply(text.toString(), keyboard);
    }

    TelegramClient.Reply redeem(long staffId, long bonusId) {
        boolean ok = bonuses.redeem(bonusId, staffId, LocalDate.now(MINSK));
        return TelegramClient.Reply.of(ok ? "✅ Скидка применена." : "⛔ Скидка недоступна для применения.");
    }

    // ---- /events (организатор) ----
    TelegramClient.Reply events(long organizerId) {
        var list = competitions.organizedEvents(organizerId);
        if (list.isEmpty()) return TelegramClient.Reply.of("Ты не организатор или соревнований пока нет.");
        var keyboard = new ArrayList<List<Map<String, String>>>();
        list.stream().limit(10).forEach(e -> keyboard.add(List.of(
            TelegramClient.button("🏅 " + e.name() + " · " + DAY.format(e.heldOn()), "ev:" + e.id()))));
        return new TelegramClient.Reply("Проведённые соревнования:", keyboard);
    }

    TelegramClient.Reply event(long organizerId, long eventId) {
        var event = competitions.organizedEvent(organizerId, eventId).orElse(null);
        if (event == null) return TelegramClient.Reply.of("Соревнование не найдено. /events");
        var text = new StringBuilder("🏅 " + event.name() + " · " + DAY.format(event.heldOn()) + "\n\nПротокол:");
        var participants = competitions.participants(organizerId, eventId);
        if (participants.isEmpty()) text.append("\nпусто.");
        participants.forEach(p -> {
            text.append("\n").append(p.place()).append(". ").append(p.fullName()).append(" · ").append(p.result());
            if (p.distinction() != null && !p.distinction().isEmpty()) text.append(" · ").append(p.distinction());
        });
        return TelegramClient.Reply.of(text.toString());
    }
}
