package com.example.sport;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "sport.demo.enabled", havingValue = "true")
class DemoData implements ApplicationRunner {
    static final String VISITOR_EMAIL = "anna.demo@sport.local";
    static final String STAFF_EMAIL = "staff.demo@sport.local";
    static final String ORGANIZER_EMAIL = "organizer.demo@sport.local";
    private static final Logger log = LoggerFactory.getLogger(DemoData.class);
    private static final ZoneId MINSK = ZoneId.of("Europe/Minsk");

    private final AccountRepository accounts;
    private final PasswordEncoder passwords;
    private final FacilityVisits visits;
    private final DiscountBonuses bonuses;
    private final Competitions competitions;

    DemoData(AccountRepository accounts, PasswordEncoder passwords, FacilityVisits visits,
             DiscountBonuses bonuses, Competitions competitions) {
        this.accounts = accounts;
        this.passwords = passwords;
        this.visits = visits;
        this.bonuses = bonuses;
        this.competitions = competitions;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (accounts.findByEmail(VISITOR_EMAIL).isPresent()) {
            return;
        }
        String hash = passwords.encode("Demo-Password-42");
        long anna = accounts.saveAndFlush(new Account("Анна Ковалёва", VISITOR_EMAIL, hash)).id();
        long staff = accounts.saveAndFlush(new Account("Сергей Тренеров", STAFF_EMAIL, hash)).id();
        long organizer = accounts.saveAndFlush(new Account("Ольга Судейкина", ORGANIZER_EMAIL, hash)).id();

        long wave = facility("ФОК «Волна»", "Минск", "53.902500", "27.561400");
        long olymp = facility("ФОК «Олимп»", "Минск", "53.912345", "27.575000");
        visits.assignStaff(wave, staff);
        visits.assignStaff(olymp, staff);
        competitions.createOrganization("Спортивный клуб «Старт»");
        long club = competitions.organizations().stream()
                .filter(o -> o.name().equals("Спортивный клуб «Старт»")).findFirst().orElseThrow().id();
        competitions.changeMembership(club, organizer, false);

        // Год посещений: последние 12 недель — без пропусков (готовая серия для бейджей).
        var random = new Random(42);
        var today = LocalDate.now(MINSK);
        var monday = today.with(DayOfWeek.MONDAY);
        for (int week = 40; week >= 1; week--) {
            int count = week <= 12 ? 3 : (random.nextInt(4) == 0 ? 0 : 2);
            var days = new ArrayList<>(List.of(0, 1, 2, 3, 4, 5, 6));
            Collections.shuffle(days, random);
            for (int i = 0; i < count; i++) {
                LocalDate date = monday.minusWeeks(week).plusDays(days.get(i));
                visits.record((week + i) % 3 == 0 ? olymp : wave, staff, anna, date, date);
            }
        }
        if (monday.isBefore(today)) {
            visits.record(wave, staff, anna, monday, monday);
        }
        // Сегодня посещения нет намеренно: QR-вход в демо даст «Вход разрешён».

        visits.saveBenefits(wave, staff, anna, 8, null, null);
        bonuses.create(wave, staff, 10, 5, 30);
        bonuses.create(olymp, staff, 15, 8, 14);
        bonuses.staffOffers(staff).stream()
                .filter(offer -> offer.facilityId() == wave && offer.cost() == 5).findFirst()
                .ifPresent(offer -> bonuses.buy(offer.id(), anna, today));

        competitions.publish(club, organizer, UUID.randomUUID(), "Плавание", "Осенний старт",
                "Бассейн «Олимп»", today.minusWeeks(6), today.minusWeeks(6),
                List.of(new Competitions.Submission(anna, "100 м вольным стилем — 1:10,15", 4, "")));
        competitions.publish(club, organizer, UUID.randomUUID(), "Плавание", "Открытый кубок по плаванию",
                "Бассейн «Олимп»", today.minusWeeks(2), today.minusWeeks(2),
                List.of(new Competitions.Submission(anna, "100 м вольным стилем — 1:08,42", 2, "")));
        log.info("Демо-данные созданы: /demo, /demo?role=staff, /demo?role=organizer");
    }

    private long facility(String name, String city, String latitude, String longitude) {
        visits.createFacility(name, new BigDecimal(latitude), new BigDecimal(longitude), city);
        return visits.facilities().stream().filter(f -> f.name().equals(name)).findFirst().orElseThrow().id();
    }
}