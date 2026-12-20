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
    "sport.telegram.bot-username=TestSportBot", "sport.telegram.enabled=true", "sport.telegram.polling=false",
    "spring.datasource.url=jdbc:h2:mem:telegram-admin;DB_CLOSE_DELAY=-1"
})
class TelegramOrganizerAdminTests {
    @Autowired TelegramOrganizer organizer;
    @Autowired TelegramAdmin admin;
    @Autowired AccountRepository accounts;
    @Autowired Competitions competitions;
    @Autowired FacilityVisits visits;
    @Autowired ProfileDirectory directory;
    @Autowired AccessJournal journal;
    @Autowired PasswordEncoder passwords;

    @Test
    void organizerPublishesAndAdminManagesPlatform() {
        var today = LocalDate.now(ZoneId.of("Europe/Minsk"));
        String hash = passwords.encode("Example-Secret-42");
        long adminId = accounts.findByEmail("admin@example.org").orElseThrow().id();
        long organizerId = accounts.saveAndFlush(new Account("Организатор", "org-tg@example.org", hash)).id();
        long athleteId = accounts.saveAndFlush(new Account("Спортсмен", "athlete-tg@example.org", hash)).id();

        competitions.createOrganization("Лига ТГ");
        long organization = competitions.organizations().stream()
            .filter(o -> o.name().equals("Лига ТГ")).findFirst().orElseThrow().id();
        competitions.changeMembership(organization, organizerId, false);

        assertNotNull(organizer.start(organizerId).keyboard());
        organizer.chooseOrg(organizerId, organization);
        organizer.accept(organizerId, "Плавание");
        organizer.accept(organizerId, "Кубок ТГ");
        organizer.accept(organizerId, "Бассейн");
        organizer.accept(organizerId, "сегодня");
        String row = "Спортсмен; 100 м — 1:08,42; 1";
        assertTrue(organizer.accept(organizerId, row + "\n" + row).keyboard().isEmpty());
        String token = organizer.accept(organizerId, row).keyboard().getFirst().getFirst().get("callback_data").substring(4);
        assertTrue(organizer.confirm(organizerId, "old").text().contains("Нет черновика"));
        assertTrue(organizer.confirm(organizerId, token).text().contains("Опубликовано"));
        assertTrue(competitions.hasResults(athleteId));
        assertEquals(1, visits.points(athleteId, today).balance());
        assertTrue(organizer.confirm(organizerId, token).text().contains("Нет черновика"));

        admin.startFacility(adminId);
        admin.accept(adminId, "ФОК Админ");
        admin.accept(adminId, "Минск");
        assertTrue(admin.accept(adminId, "53.9025,27.5614").text().contains("создан"));
        assertTrue(visits.facilities().stream().anyMatch(f -> f.name().equals("ФОК Админ")));

        admin.startOrganization(adminId);
        assertTrue(admin.accept(adminId, "Клуб ТГ").text().contains("создана"));

        assertTrue(admin.search("Спортсмен").text().contains("Найдено"));
        assertTrue(admin.userCard(athleteId).text().contains("athlete-tg@example.org"));
        assertTrue(admin.stats().text().contains("Пользователей"));

        // проверка интеграции с журналом назначений
        assertTrue(admin.setObserver(adminId, athleteId, true).text().contains("включён"));
        assertTrue(directory.isObserver(athleteId));
        long facility = visits.facilities().stream().filter(f -> f.name().equals("ФОК Админ")).findFirst().orElseThrow().id();
        admin.assignFacility(adminId, athleteId, facility, true);
        admin.assignFacility(adminId, athleteId, facility, true);
        admin.assignOrganization(adminId, athleteId, organization, true);
        assertTrue(visits.directFacilityIds(athleteId).contains(facility));
        assertTrue(competitions.directOrganizationIds(athleteId).contains(organization));
        assertEquals(3, journal.changes("Спортсмен", null, 0).size());
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
            () -> admin.setObserver(organizerId, athleteId, false));
        admin.setObserver(adminId, athleteId, false);
        assertFalse(directory.isObserver(athleteId));
    }
}
