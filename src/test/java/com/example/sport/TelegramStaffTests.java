package com.example.sport;

import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
    "SPORT_ADMIN_EMAIL=admin@example.org", "SPORT_ADMIN_PASSWORD=Integration-Only-42",
    "sport.telegram.enabled=true", "sport.telegram.polling=false",
    "sport.telegram.bot-username=TestSportBot", "sport.public-url=https://example.test",
    "spring.datasource.url=jdbc:h2:mem:telegram-staff;DB_CLOSE_DELAY=-1"
})
class TelegramStaffTests {
    @Autowired TelegramStaff staff;
    @Autowired AccountRepository accounts;
    @Autowired FacilityVisits visits;
    @Autowired DiscountBonuses bonuses;
    @Autowired TelegramAmateur amateur;
    @Autowired Competitions competitions;
    @Autowired PasswordEncoder passwords;

    @Test
    void visitDialogRecordsAndQrGenerates() throws Exception {
        String hash = passwords.encode("Example-Secret-42");
        long staffId = accounts.saveAndFlush(new Account("Сотрудник", "staff2@example.org", hash)).id();
        long visitorId = accounts.saveAndFlush(new Account("Посетитель", "visitor2@example.org", hash)).id();
        visits.createFacility("ФОК ТГ2", null, null, "Минск");
        long facility = visits.facilities().stream().filter(f -> f.name().equals("ФОК ТГ2")).findFirst().orElseThrow().id();
        visits.assignStaff(facility, staffId);
        visits.saveBenefits(facility, staffId, visitorId, 5, null, null);

        assertNotNull(staff.visitFacilities(staffId, false).keyboard());
        assertTrue(staff.startVisit(staffId, facility, false).text().contains("ФИО"));
        assertTrue(staff.accept(staffId, "Посетитель").text().contains("Дата"));
        assertTrue(staff.accept(staffId, "31.02.2026").text().contains("Не понял"));
        var confirm = staff.accept(staffId, "сегодня");
        assertNotNull(confirm.keyboard());
        assertTrue(staff.confirmVisit(staffId, confirm.keyboard().getFirst().getFirst().get("callback_data").substring(4)).text().contains("записано"));
        assertEquals(1, visits.points(visitorId, LocalDate.now(ZoneId.of("Europe/Minsk"))).balance());

        assertNotNull(staff.qrPng(staffId, facility, false));
        assertTrue(staff.visitors(staffId, facility).text().contains("Посетитель"));

        bonuses.create(facility, staffId, 10, 1, 30);
        long offer = bonuses.catalog("Минск").stream().findFirst().orElseThrow().id();
        var purchase = amateur.confirm(visitorId, offer);
        String token = purchase.keyboard().getFirst().getFirst().get("callback_data").substring(6);
        assertTrue(amateur.buy(visitorId, token).text().contains("куплена"));
        assertTrue(amateur.buy(visitorId, token).text().contains("устарела"));
        staff.startRedeem(staffId);
        var redeem = staff.accept(staffId, "Посетитель");
        long bonus = Long.parseLong(redeem.keyboard().getFirst().getFirst().get("callback_data").substring(4));
        assertTrue(staff.redeem(visitorId, bonus).text().contains("недоступна"));
        assertTrue(staff.redeem(staffId, bonus).text().contains("применена"));
        assertTrue(staff.redeem(staffId, bonus).text().contains("недоступна"));
        assertNull(staff.qrPng(visitorId, facility, false));
        assertFalse(staff.visitors(visitorId, facility).text().contains("Посетитель"));
    }

    @Test
    void calendarAndOrganizerProtocol() {
        long organizer = accounts.saveAndFlush(new Account("Тренер", "coach@example.org", "disabled")).id();
        long athlete = accounts.saveAndFlush(new Account("Спортсмен", "runner@example.org", "disabled")).id();
        competitions.createOrganization("Клуб бега");
        long club = competitions.organizations().stream().filter(o -> o.name().equals("Клуб бега")).findFirst().orElseThrow().id();
        competitions.changeMembership(club, organizer, false);
        var day = LocalDate.now(ZoneId.of("Europe/Minsk"));
        long event = competitions.publish(club, organizer, java.util.UUID.randomUUID(), "Бег", "Забег", "Минск",
            day, day, java.util.List.of(new Competitions.Submission(athlete, "10 с", 1, ""))).orElseThrow();
        assertFalse(staff.events(organizer).keyboard().isEmpty());
        assertTrue(staff.event(organizer, event).text().contains("Спортсмен"));
        assertFalse(staff.event(athlete, event).text().contains("Спортсмен"));
        var calendar = amateur.calendar(athlete, null);
        assertTrue(calendar.text().contains("Забег"));
        assertEquals(2, calendar.keyboard().getFirst().size());
        String next = calendar.keyboard().getFirst().getLast().get("callback_data").substring(4);
        assertFalse(amateur.calendar(athlete, next).text().contains("Забег"));
    }
}
