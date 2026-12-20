package com.example.sport;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import javax.imageio.ImageIO;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;
import java.time.YearMonth;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.flywaydb.core.Flyway;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.unauthenticated;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"sport.public-url=https://sport.example///", "SPORT_ADMIN_EMAIL=admin@example.org", "SPORT_ADMIN_PASSWORD=Integration-Only-42"})
@AutoConfigureMockMvc
class SportApplicationTests {

    @Autowired
    MockMvc mvc;

    @Autowired
    AccountRepository accounts;

    @Autowired
    PasswordEncoder passwords;

    @Autowired
    FacilityVisits visits;

    @Autowired
    DiscountBonuses bonuses;

    @Autowired
    Competitions competitions;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    CustomRoles roles;

    @Test
    void phoneCheckInSpendsOneVisitAndRejectsExpiredCodes() throws Exception {
        String email = "qr-visitor@example.org";
        long visitor = accounts.saveAndFlush(new Account("Посетитель QR", email, passwords.encode("Example-Secret-42"))).id();
        visits.createFacility("ФОК для QR", null, null, null);
        long facility = visits.facilities().stream().filter(f -> f.name().equals("ФОК для QR")).findFirst().orElseThrow().id();
        OffsetDateTime now = OffsetDateTime.now();
        UUID token = UUID.randomUUID();
        UUID expired = UUID.randomUUID();
        for (UUID code : java.util.List.of(token, expired)) {
            jdbc.sql("INSERT INTO facility_checkin_codes (facility_id, expires_at, token) VALUES (:facility, :expiry, :token)")
                .param("facility", facility).param("expiry", code.equals(token) ? now.plusMinutes(5) : now.minusSeconds(1))
                .param("token", code.toString()).update();
        }
        var signedIn = user(email).roles("AMATEUR");
        mvc.perform(post("/check-in/{token}", expired).with(signedIn).with(csrf()))
            .andExpect(content().string(containsString("Код истёк")));
        mvc.perform(post("/check-in/{token}", token).with(signedIn).with(csrf()))
            .andExpect(content().string(containsString("В абонементе нет занятий")));
        jdbc.sql("INSERT INTO facility_subscriptions (facility_id, account_id, remaining_visits) VALUES (:facility, :visitor, 1)")
            .param("facility", facility).param("visitor", visitor).update();
        mvc.perform(post("/check-in/{token}", token).with(signedIn).with(csrf()))
            .andExpect(content().string(containsString("Вход разрешён")));
        mvc.perform(post("/check-in/{token}", token).with(signedIn).with(csrf()))
            .andExpect(content().string(containsString("Вход уже зарегистрирован")));
        var admin = user("admin@example.org").roles("ADMIN");
        mvc.perform(get("/staff/check-in/{id}", facility).with(admin))
            .andExpect(content().string(containsString("src=\"/theme.js\"")))
            .andExpect(content().string(containsString("class=\"theme-switch\"")))
            .andExpect(content().string(containsString("data-recent")));
        mvc.perform(get("/staff/check-in/{id}/link", facility).with(admin))
            .andExpect(content().string(containsString("https://sport.example/check-in/")));
        mvc.perform(get("/staff/check-in/{id}/recent", facility).with(signedIn))
            .andExpect(status().isForbidden());
        mvc.perform(get("/staff/check-in/{id}/recent", facility).with(admin))
            .andExpect(content().string(containsString("admitted")))
            .andExpect(content().string(containsString("duplicate")))
            .andExpect(content().string(containsString("denied")));
        assertEquals(0, visits.subscriptions(visitor).getFirst().remainingVisits());
        LocalDate today = LocalDate.now(ZoneId.of("Europe/Minsk"));
        assertEquals(1, visits.points(visitor, today).balance());
        assertEquals(0, visits.expiringSoon(visitor, today.plusMonths(3).minusDays(8)).size());
        assertEquals(1, visits.expiringSoon(visitor, today.plusMonths(3).minusDays(7)).getFirst().points());
        assertEquals(0, visits.expiringSoon(visitor, today.plusMonths(3)).size());
    }

    @Test
    void customRoleCombinesScopedPermissionsAndCanBeRevoked() throws Exception {
        String email = "custom-role@example.org";
        long account = accounts.saveAndFlush(new Account("Координатор", email, passwords.encode("Example-Secret-42"))).id();
        visits.createFacility("ФОК координатора", null, null, null);
        competitions.createOrganization("Организация координатора");
        long facility = visits.facilities().stream().filter(f -> f.name().equals("ФОК координатора")).findFirst().orElseThrow().id();
        long organization = competitions.organizations().stream().filter(o -> o.name().equals("Организация координатора"))
            .findFirst().orElseThrow().id();
        var admin = user("admin@example.org").roles("ADMIN");
        var coordinator = user(email).roles("AMATEUR");
        mvc.perform(get("/admin/roles").with(coordinator)).andExpect(status().isForbidden());
        mvc.perform(post("/admin/roles").with(admin).with(csrf()).param("name", "Пустая роль"))
            .andExpect(flash().attribute("notice", "Выберите хотя бы одно право для роли."));
        mvc.perform(post("/admin/roles").with(admin).with(csrf()).param("name", "Координатор проекта")
                .param("facilityId", Long.toString(facility)).param("organizationId", Long.toString(organization)).param("observer", "true"))
            .andExpect(flash().attribute("notice", "Роль создана."));
        long role = roles.all().getFirst().id();
        mvc.perform(get("/admin/roles").with(admin)).andExpect(content().string(containsString("Координатор проекта")));
        mvc.perform(post("/admin/users/{id}/custom-role", account).with(admin).with(csrf()).param("roleId", Long.toString(role)))
            .andExpect(flash().attribute("notice", "Роль назначена."));
        mvc.perform(get("/staff/visitors").with(coordinator)).andExpect(status().isOk());
        mvc.perform(get("/organizer/competitions").with(coordinator)).andExpect(status().isOk());
        mvc.perform(get("/observer/athletes").with(coordinator)).andExpect(status().isOk());
        mvc.perform(get("/admin/users/{id}", account).with(admin))
            .andExpect(content().string(containsString("через настраиваемую роль")));

        visits.assignStaff(facility, account);
        assertEquals(1, visits.assignedFacilities(account).size());
        mvc.perform(post("/admin/users/{id}/custom-role", account).with(admin).with(csrf())
                .param("roleId", Long.toString(role)).param("remove", "true"))
            .andExpect(flash().attribute("notice", "Роль отозвана."));
        mvc.perform(get("/staff/visitors").with(coordinator)).andExpect(status().isOk());
        mvc.perform(get("/organizer/competitions").with(coordinator)).andExpect(status().isForbidden());
        mvc.perform(get("/observer/athletes").with(coordinator)).andExpect(status().isForbidden());
        visits.removeStaff(facility, account);
        mvc.perform(get("/staff/visitors").with(coordinator)).andExpect(status().isForbidden());
    }

    @Test
    void pointMigrationPreservesPreviouslySpentVisitCredits() {
        var dataSource = new DriverManagerDataSource("jdbc:h2:mem:legacy-points;DB_CLOSE_DELAY=-1", "sa", "");
        Flyway.configure().dataSource(dataSource).target("10").load().migrate();
        JdbcClient old = JdbcClient.create(dataSource);
        for (String statement : java.util.List.of(
                "INSERT INTO accounts (id, full_name, email, password_hash, role) VALUES (10, 'Участник', 'legacy@example.org', 'hash', 'AMATEUR')",
                "INSERT INTO facilities (id, name) VALUES (20, 'Старый ФОК')",
                """
                INSERT INTO facility_visits (id, facility_id, visitor_id, recorded_by, visited_on, awarded_on, awarded_points, expires_on)
                VALUES (30, 20, 10, 10, DATE '2026-01-01', DATE '2026-01-02', 2, DATE '2026-04-02')
                """,
                "INSERT INTO bonus_offers (id, facility_id, discount_percent, cost, valid_days) VALUES (40, 20, 10, 1, 30)",
                """
                INSERT INTO purchased_bonuses (id, offer_id, account_id, purchased_on, expires_on)
                VALUES (50, 40, 10, DATE '2026-01-03', DATE '2026-02-02')
                """,
                "INSERT INTO bonus_point_spends (bonus_id, visit_id, points) VALUES (50, 30, 1)")) {
            old.sql(statement).update();
        }
        Flyway.configure().dataSource(dataSource).load().migrate();
        var available = new PointCredits(old).available(10, LocalDate.of(2026, 1, 4));
        assertEquals(1, available.size());
        assertEquals(1, available.getFirst().remaining());
        assertEquals(LocalDate.of(2026, 4, 2), available.getFirst().expiresOn());
        assertEquals(1L, old.sql("SELECT COUNT(*) FROM point_spends WHERE bonus_id = 50").query(Long.class).single());
    }

    @Test
    void visitorCanRegisterAndSignInAsAmateur() throws Exception {
        mvc.perform(get("/login"))
            .andExpect(status().isOk())
            .andExpect(content().string(org.hamcrest.Matchers.containsString("href=\"/preview\"")));
        mvc.perform(get("/preview"))
            .andExpect(status().isOk())
            .andExpect(unauthenticated())
            .andExpect(view().name("preview"));
        mvc.perform(get("/preview.js")).andExpect(status().isOk());
        mvc.perform(get("/facility-map.js")).andExpect(status().isOk());
        mvc.perform(get("/register")).andExpect(status().isOk());
        mvc.perform(get("/")).andExpect(status().is3xxRedirection());
        mvc.perform(post("/register").with(csrf())
                .param("fullName", "Иван Петров")
                .param("email", "Sport@Example.org")
                .param("password", "Example-Secret-42"))
            .andExpect(redirectedUrl("/login?registered"));
        mvc.perform(post("/register").with(csrf())
                .param("fullName", "Другой пользователь")
                .param("email", "sport@example.org")
                .param("password", "Example-Secret-43"))
            .andExpect(status().isOk())
            .andExpect(model().attributeHasFieldErrors("registration", "email"));
        mvc.perform(formLogin("/login").user("email", "SPORT@example.org").password("Example-Secret-42"))
            .andExpect(authenticated().withRoles("AMATEUR"));
    }

    @Test
    void changingCredentialsRequiresCurrentPasswordAndRevokesOldSessions() throws Exception {
        String oldEmail = "settings-old@example.org";
        String newEmail = "settings-new@example.org";
        String oldPassword = "Example-Secret-42";
        String newPassword = "Example-Secret-43";
        long id = accounts.saveAndFlush(new Account("Настройки", oldEmail, passwords.encode(oldPassword))).id();
        MockHttpSession session = signIn(oldEmail, oldPassword);
        MockHttpSession otherSession = signIn(oldEmail, oldPassword);
        mvc.perform(get("/settings").session(session))
            .andExpect(content().string(containsString(oldEmail)));
        mvc.perform(post("/settings/email").session(session).with(csrf())
                .param("email", newEmail).param("currentPassword", "incorrect"))
            .andExpect(model().attributeHasFieldErrors("emailForm", "currentPassword"));
        mvc.perform(post("/settings/email").session(session).with(csrf())
                .param("email", newEmail).param("currentPassword", oldPassword))
            .andExpect(redirectedUrl("/login?emailChanged"));
        accounts.saveAndFlush(new Account("Другой аккаунт", oldEmail, passwords.encode(oldPassword)));
        mvc.perform(get("/settings").session(otherSession)).andExpect(redirectedUrl("/login"));
        assertEquals(id, accounts.findByEmail(newEmail).orElseThrow().id());

        MockHttpSession updated = signIn(newEmail, oldPassword);
        mvc.perform(post("/settings/password").session(updated).with(csrf())
                .param("currentPassword", oldPassword).param("newPassword", newPassword).param("confirmation", "mismatch"))
            .andExpect(model().attributeHasFieldErrors("passwordForm", "confirmation"));
        mvc.perform(post("/settings/password").session(updated).with(csrf())
                .param("currentPassword", oldPassword).param("newPassword", newPassword).param("confirmation", newPassword))
            .andExpect(redirectedUrl("/login?passwordChanged"));
        mvc.perform(formLogin("/login").user("email", newEmail).password(oldPassword)).andExpect(unauthenticated());
        signIn(newEmail, newPassword);
    }

    private MockHttpSession signIn(String email, String password) throws Exception {
        return (MockHttpSession) mvc.perform(formLogin("/login").user("email", email).password(password))
            .andExpect(authenticated()).andReturn().getRequest().getSession(false);
    }

    @Test
    void assignedStaffCanAwardPointsOnlyForTheirFacility() throws Exception {
        String staffEmail = "staff@example.org";
        String visitorEmail = "visitor@example.org";
        String hash = passwords.encode("Example-Secret-42");
        accounts.saveAndFlush(new Account("Сотрудник", staffEmail, hash));
        accounts.saveAndFlush(new Account("Посетитель", visitorEmail, hash));
        var admin = user("admin@example.org").roles("ADMIN");
        var staff = user(staffEmail).roles("AMATEUR");
        var visitor = user(visitorEmail).roles("AMATEUR");
        LocalDate today = LocalDate.now(ZoneId.of("Europe/Minsk"));

        mvc.perform(get("/admin/facilities").with(visitor)).andExpect(status().isForbidden());
        for (String name : new String[] {"Бассейн", "Стадион"}) {
            mvc.perform(post("/admin/facilities").with(admin).with(csrf()).param("name", name))
                .andExpect(redirectedUrl("/admin/facilities"));
        }
        long poolId = visits.facilities().stream().filter(f -> f.name().equals("Бассейн")).findFirst().orElseThrow().id();
        long stadiumId = visits.facilities().stream().filter(f -> f.name().equals("Стадион")).findFirst().orElseThrow().id();
        mvc.perform(post("/admin/facilities/location").with(visitor).with(csrf())
                .param("facilityId", Long.toString(poolId)).param("latitude", "53.912345").param("longitude", "27.560001"))
            .andExpect(status().isForbidden());
        mvc.perform(post("/admin/facilities/location").with(admin).with(csrf())
                .param("facilityId", Long.toString(poolId)).param("latitude", "90").param("longitude", "27.560001"))
            .andExpect(flash().attribute("notice", "Укажите допустимые широту и долготу."));
        mvc.perform(post("/admin/facilities/location").with(admin).with(csrf())
                .param("facilityId", Long.toString(poolId)).param("latitude", "53.912345").param("longitude", "27.560001"))
            .andExpect(flash().attribute("notice", "Точка ФОК сохранена."));
        mvc.perform(post("/admin/facilities/city").with(visitor).with(csrf())
                .param("facilityId", Long.toString(poolId)).param("city", "Брест"))
            .andExpect(status().isForbidden());
        mvc.perform(post("/admin/facilities/city").with(admin).with(csrf())
                .param("facilityId", Long.toString(poolId)).param("city", " Брест "))
            .andExpect(flash().attribute("notice", "Город ФОК сохранён."));
        long staffAccount = accounts.findByEmail(staffEmail).orElseThrow().id();
        mvc.perform(post("/admin/users/{id}/facility-access", staffAccount).with(visitor).with(csrf())
                .param("facilityId", Long.toString(poolId)))
            .andExpect(status().isForbidden());
        mvc.perform(post("/admin/users/{id}/facility-access", staffAccount).with(admin).with(csrf())
                .param("facilityId", Long.toString(poolId)))
            .andExpect(redirectedUrl("/admin/users/" + staffAccount));
        mvc.perform(get("/admin/users/{id}", staffAccount).with(admin))
            .andExpect(content().string(containsString("Сотрудник ФОК «Бассейн»")));
        mvc.perform(get("/admin/facilities").with(admin))
            .andExpect(content().string(containsString(staffEmail)))
            .andExpect(content().string(containsString("Брест")))
            .andExpect(content().string(containsString("data-latitude=\"53.912345\"")))
            .andExpect(content().string(containsString("/facility-map.js")));
        mvc.perform(get("/staff/visits").with(staff))
            .andExpect(content().string(containsString("Бассейн")));
        mvc.perform(get("/people/suggestions").with(staff).param("q", "посет"))
            .andExpect(status().isOk()).andExpect(content().string(containsString("Посетитель")));
        mvc.perform(get("/people/suggestions").with(staff).param("q", visitorEmail))
            .andExpect(content().string("[]"));
        mvc.perform(get("/staff/visits").with(staff).param("q", "посетитель"))
            .andExpect(content().string(containsString(visitorEmail)));
        mvc.perform(get("/staff/visits").with(staff).param("email", "Посетитель"))
            .andExpect(content().string(containsString("value=\"" + "Посетитель" + "\"")));
        mvc.perform(post("/staff/visits").with(staff).with(csrf())
                .param("facilityId", Long.toString(stadiumId)).param("email", "Посетитель").param("date", today.toString()))
            .andExpect(status().isForbidden());
        mvc.perform(get("/staff/visitors").with(staff).param("facilityId", Long.toString(stadiumId)))
            .andExpect(status().isForbidden());
        mvc.perform(post("/staff/visitors/benefits").with(staff).with(csrf())
                .param("facilityId", Long.toString(stadiumId)).param("email", "Посетитель").param("remaining", "2"))
            .andExpect(status().isForbidden());
        mvc.perform(post("/staff/visitors/benefits").with(staff).with(csrf())
                .param("facilityId", Long.toString(poolId)).param("email", "Посетитель").param("remaining", "2")
                .param("discount", "15").param("expiresOn", today.plusDays(15).toString()))
            .andExpect(redirectedUrl("/staff/visitors?facilityId=" + poolId));
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(post("/staff/visits").with(staff).with(csrf())
                    .param("facilityId", Long.toString(poolId)).param("email", "Посетитель").param("date", today.minusDays(1).toString()))
                .andExpect(redirectedUrl("/staff/visits"));
        }
        long visitorId = accounts.findByEmail(visitorEmail).orElseThrow().id();
        long staffId = accounts.findByEmail(staffEmail).orElseThrow().id();
        var visitorRow = visits.visitors(poolId, staffId, "посетитель").getFirst();
        assertEquals(1, visitorRow.remainingVisits());
        assertEquals(1L, visitorRow.visitCount());
        assertEquals(today.minusDays(1), visitorRow.lastVisit());
        mvc.perform(get("/staff/visitors").with(staff).param("q", "посетитель"))
            .andExpect(content().string(containsString(visitorEmail)))
            .andExpect(content().string(containsString("15% до")));
        mvc.perform(get("/bonuses").with(visitor))
            .andExpect(content().string(containsString("Осталось занятий")))
            .andExpect(content().string(containsString("15%")))
            .andExpect(content().string(containsString("Активна")));
        mvc.perform(get("/bonuses").with(staff))
            .andExpect(content().string(containsString("Бонусы отсутствуют.")))
            .andExpect(content().string(org.hamcrest.Matchers.not(containsString("15%"))));
        LocalDate past = today.minusMonths(4);
        assertEquals(FacilityVisits.RecordResult.RECORDED, visits.record(poolId, staffId, visitorId, past, past));
        assertEquals(0, visits.points(visitorId, today.plusMonths(3)).balance());
        mvc.perform(get("/points").with(visitor).param("from", today.toString()))
            .andExpect(content().string(containsString("<strong>1</strong>")))
            .andExpect(content().string(containsString("Бассейн")));
        mvc.perform(get("/points").with(visitor).param("ascending", "true"))
            .andExpect(content().string(containsString("/points?from=" + today.withDayOfMonth(1)
                + "&amp;to=" + today + "&amp;ascending=true")));
        mvc.perform(get("/activity").with(visitor).param("from", today.toString()).param("to", today.toString()))
            .andExpect(content().string(containsString("За этот период записей нет.")));
        mvc.perform(get("/activity/calendar").with(visitor).param("month", YearMonth.from(today.minusDays(1)).toString()))
            .andExpect(status().isOk())
            .andExpect(content().string(containsString("Посещение ФОК «Бассейн»")));
        mvc.perform(get("/activity").with(staff))
            .andExpect(content().string(containsString("За этот период записей нет.")));
        mvc.perform(post("/admin/users/{id}/facility-access", staffAccount).with(admin).with(csrf())
                .param("facilityId", Long.toString(poolId)).param("remove", "true"))
            .andExpect(redirectedUrl("/admin/users/" + staffAccount));
        mvc.perform(get("/staff/visits").with(staff)).andExpect(status().isForbidden());
    }

    @Test
    void discountPurchaseSpendsOldestPointsAndCanBeRedeemedOnlyOnce() throws Exception {
        String staffEmail = "discount-staff@example.org";
        String buyerEmail = "discount-buyer@example.org";
        String otherEmail = "other-discount-staff@example.org";
        LocalDate today = LocalDate.now(ZoneId.of("Europe/Minsk"));
        String hash = passwords.encode("Example-Secret-42");
        long staffId = accounts.saveAndFlush(new Account("Сотрудник ФОК", staffEmail, hash)).id();
        long buyerId = accounts.saveAndFlush(new Account("Покупатель", buyerEmail, hash)).id();
        long otherId = accounts.saveAndFlush(new Account("Другой сотрудник", otherEmail, hash)).id();
        mvc.perform(post("/admin/facilities").with(user("admin@example.org").roles("ADMIN")).with(csrf())
                .param("name", "Фитнес-центр").param("city", "Минск")
                .param("latitude", "53.902500").param("longitude", "27.561400"))
            .andExpect(flash().attribute("notice", "ФОК добавлен."));
        long facilityId = visits.facilities().stream().filter(f -> f.name().equals("Фитнес-центр")).findFirst().orElseThrow().id();
        visits.assignStaff(facilityId, staffId);
        LocalDate earlier = today.minusMonths(1);
        visits.record(facilityId, staffId, buyerId, earlier, earlier);
        visits.record(facilityId, staffId, buyerId, today, today);

        var staff = user(staffEmail).roles("AMATEUR");
        var buyer = user(buyerEmail).roles("AMATEUR");
        mvc.perform(post("/staff/bonuses").with(staff).with(csrf())
                .param("facilityId", Long.toString(facilityId)).param("discount", "10").param("cost", "1").param("days", "30"))
            .andExpect(flash().attribute("notice", "Предложение опубликовано."));
        long offer = bonuses.staffOffers(staffId).getFirst().id();
        mvc.perform(get("/staff/bonuses").with(staff)).andExpect(status().isOk());
        mvc.perform(get("/bonuses/catalog").with(buyer).param("city", "минск"))
            .andExpect(content().string(containsString("Фитнес-центр")))
            .andExpect(content().string(containsString("data-offer-facility=\"" + facilityId + "\"")))
            .andExpect(content().string(containsString("data-latitude=\"53.902500\"")));
        mvc.perform(get("/bonuses/catalog").with(buyer).param("city", "Брест"))
            .andExpect(content().string(containsString("В городе «Брест» доступных предложений пока нет.")))
            .andExpect(content().string(org.hamcrest.Matchers.not(containsString("data-offer-facility"))));
        mvc.perform(post("/bonuses/catalog/{offer}/buy", offer).with(buyer).with(csrf()).param("city", "Минск"))
            .andExpect(redirectedUrl("/bonuses/catalog?city=%D0%9C%D0%B8%D0%BD%D1%81%D0%BA"))
            .andExpect(flash().attribute("notice", "Скидка приобретена. Она доступна в разделе «Бонусы»."));
        assertEquals(1, visits.points(buyerId, today).balance());
        assertEquals(today.plusMonths(3), visits.points(buyerId, today).next().expiresOn());
        assertEquals(DiscountBonuses.PurchaseResult.INSUFFICIENT, bonuses.buy(offer, otherId, today));
        mvc.perform(get("/points").with(buyer))
            .andExpect(content().string(containsString("Скидка на абонемент ФОК")))
            .andExpect(content().string(containsString(">-1<")));

        mvc.perform(post("/staff/bonuses/{offer}/disable", offer).with(staff).with(csrf()))
            .andExpect(flash().attribute("notice", "Предложение отключено."));
        assertEquals(DiscountBonuses.PurchaseResult.UNAVAILABLE, bonuses.buy(offer, buyerId, today));
        mvc.perform(get("/bonuses/catalog").with(buyer))
            .andExpect(content().string(org.hamcrest.Matchers.not(containsString("data-offer-facility"))));
        long bonus = bonuses.userBonuses(buyerId).getFirst().id();
        mvc.perform(get("/bonuses").with(buyer)).andExpect(content().string(containsString("Активна")));
        mvc.perform(get("/staff/bonuses/redeem").with(staff).param("email", "Покупатель"))
            .andExpect(content().string(containsString("Покупатель")));
        mvc.perform(get("/staff/bonuses/redeem").with(staff).param("q", "покупатель"))
            .andExpect(content().string(containsString(buyerEmail)));
        assertEquals(false, bonuses.redeem(bonus, otherId, today));
        mvc.perform(post("/staff/bonuses/{bonus}/redeem", bonus).with(staff).with(csrf()))
            .andExpect(flash().attribute("notice", "Скидка применена."));
        mvc.perform(post("/staff/bonuses/{bonus}/redeem", bonus).with(staff).with(csrf()))
            .andExpect(flash().attribute("notice", "Скидка недоступна для применения."));
        mvc.perform(get("/bonuses").with(buyer)).andExpect(content().string(containsString("Использована")));
    }

    @Test
    void organizerPublishesResultsAndOnlyParticipantsSeeTheirOwn() throws Exception {
        String hash = passwords.encode("Example-Secret-42");
        String organizerEmail = "competition-staff@example.org";
        String firstEmail = "first-athlete@example.org";
        String secondEmail = "second-athlete@example.org";
        accounts.saveAndFlush(new Account("Организатор", organizerEmail, hash));
        accounts.saveAndFlush(new Account("Анна Сергеева", firstEmail, hash));
        accounts.saveAndFlush(new Account("Олег Иванов", secondEmail, hash));
        var admin = user("admin@example.org").roles("ADMIN");
        var organizer = user(organizerEmail).roles("AMATEUR");
        var athlete = user(firstEmail).roles("AMATEUR");
        var other = user(secondEmail).roles("AMATEUR");
        var date = LocalDate.now(ZoneId.of("Europe/Minsk"));

        mvc.perform(get("/admin/organizations").with(athlete)).andExpect(status().isForbidden());
        mvc.perform(post("/admin/organizations").with(admin).with(csrf()).param("name", "Лига бега"))
            .andExpect(redirectedUrl("/admin/organizations"));
        long organization = competitions.organizations().stream().filter(o -> o.name().equals("Лига бега")).findFirst().orElseThrow().id();
        long organizerAccount = accounts.findByEmail(organizerEmail).orElseThrow().id();
        mvc.perform(post("/admin/users/{id}/organization-access", organizerAccount).with(admin).with(csrf())
                .param("organizationId", Long.toString(organization)))
            .andExpect(flash().attribute("notice", "Доступ организатора открыт."));
        mvc.perform(get("/admin/organizations").with(admin))
            .andExpect(content().string(containsString(organizerEmail)));
        Object token = mvc.perform(get("/organizer/competitions/new").with(organizer))
            .andExpect(content().string(containsString("Лига бега")))
            .andReturn().getModelAndView().getModel().get("submissionToken");
        java.util.function.Supplier<org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder> submission =
            () -> post("/organizer/competitions").with(csrf())
                .param("organizationId", Long.toString(organization)).param("submissionToken", token.toString())
                .param("sport", "Лёгкая атлетика").param("name", "Забег на стадионе")
                .param("venue", "Стадион").param("heldOn", date.toString())
                .param("email", "Анна Сергеева", "Олег Иванов").param("result", "12,4 секунды", "13,6 секунды")
                .param("place", "1", "2").param("distinction", "Первый разряд", "");
        mvc.perform(submission.get().with(athlete)).andExpect(status().isForbidden());
        try (var requests = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<org.springframework.test.web.servlet.MvcResult> publish = () ->
                mvc.perform(submission.get().with(organizer))
                    .andExpect(status().is3xxRedirection()).andReturn();
            var concurrent = requests.invokeAll(java.util.List.of(publish, publish));
            var first = concurrent.get(0).get();
            var second = concurrent.get(1).get();
            assertEquals(first.getResponse().getRedirectedUrl(), second.getResponse().getRedirectedUrl());
            assertEquals(java.util.Set.of("Соревнование и результаты опубликованы.", "Это соревнование уже опубликовано."),
                java.util.Set.of(first.getFlashMap().get("notice"), second.getFlashMap().get("notice")));
        }

        var events = competitions.organizedEvents(accounts.findByEmail(organizerEmail).orElseThrow().id());
        assertEquals(1, events.size());
        long event = events.getFirst().id();
        mvc.perform(submission.get().with(organizer))
            .andExpect(redirectedUrl("/organizer/competitions/" + event))
            .andExpect(flash().attribute("notice", "Это соревнование уже опубликовано."));
        mvc.perform(get("/organizer/competitions").with(organizer))
            .andExpect(content().string(containsString("Забег на стадионе")));
        mvc.perform(get("/organizer/competitions/{id}", event).with(organizer))
            .andExpect(content().string(containsString("Олег Иванов")));
        mvc.perform(get("/organizer/competitions/{id}", event).with(other))
            .andExpect(status().isNotFound());
        mvc.perform(get("/competitions").with(athlete).param("byPlace", "true"))
            .andExpect(content().string(containsString("12,4 секунды")))
            .andExpect(content().string(org.hamcrest.Matchers.not(containsString("13,6 секунды"))));
        mvc.perform(get("/competitions/calendar").with(athlete).param("month", YearMonth.from(date).toString()))
            .andExpect(content().string(containsString("Забег на стадионе")));
        mvc.perform(get("/").with(athlete))
            .andExpect(content().string(containsString("Профессионал")));
        long athleteId = accounts.findByEmail(firstEmail).orElseThrow().id();
        long observerId = accounts.findByEmail(organizerEmail).orElseThrow().id();
        assertEquals(1, visits.points(athleteId, date).balance());
        assertEquals(date.plusMonths(3), visits.points(athleteId, date).next().expiresOn());
        mvc.perform(get("/points").with(athlete))
            .andExpect(content().string(containsString("Участие в соревновании «Забег на стадионе»")));
        visits.createFacility("ФОК для смешанного баланса", null, null, null);
        long rewardFacility = visits.facilities().stream()
            .filter(f -> f.name().equals("ФОК для смешанного баланса")).findFirst().orElseThrow().id();
        visits.assignStaff(rewardFacility, observerId);
        assertEquals(FacilityVisits.RecordResult.RECORDED, visits.record(rewardFacility, observerId, athleteId, date, date));
        assertEquals(2, visits.points(athleteId, date).balance());
        org.junit.jupiter.api.Assertions.assertTrue(bonuses.create(rewardFacility, observerId, 10, 2, 30));
        long mixedOffer = bonuses.staffOffers(observerId).getFirst().id();
        assertEquals(DiscountBonuses.PurchaseResult.PURCHASED, bonuses.buy(mixedOffer, athleteId, date));
        assertEquals(0, visits.points(athleteId, date).balance());
        bonuses.disable(mixedOffer, observerId);
        visits.removeStaff(rewardFacility, observerId);
        var rawPhoto = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(640, 320, BufferedImage.TYPE_INT_RGB), "PNG", rawPhoto);
        mvc.perform(multipart("/settings/photo").file(new MockMultipartFile("photo", "bad.png", "image/png", new byte[] {1}))
                .with(athlete).with(csrf()))
            .andExpect(flash().attribute("photoNotice", "Выберите фото JPEG или PNG до 2 МБ и до 4096 × 4096 пикселей."));
        mvc.perform(multipart("/settings/photo").file(new MockMultipartFile("photo", "athlete.png", "image/png", rawPhoto.toByteArray()))
                .with(athlete).with(csrf()))
            .andExpect(redirectedUrl("/settings"))
            .andExpect(flash().attribute("photoNotice", "Фото профиля сохранено."));
        mvc.perform(get("/profile-photos/{id}", athleteId).with(other)).andExpect(status().isNotFound());
        byte[] stored = mvc.perform(get("/profile-photos/{id}", athleteId).with(athlete))
            .andExpect(content().contentType(MediaType.IMAGE_JPEG))
            .andReturn().getResponse().getContentAsByteArray();
        assertEquals(256, ImageIO.read(new ByteArrayInputStream(stored)).getWidth());
        mvc.perform(get("/sport-profile").with(athlete))
            .andExpect(content().string(containsString("Первый разряд")));
        mvc.perform(get("/admin/users").with(admin).param("q", "сергеева"))
            .andExpect(content().string(containsString(firstEmail)));
        mvc.perform(get("/admin/users/{id}", athleteId).with(admin))
            .andExpect(content().string(containsString("Забег на стадионе")));
        mvc.perform(get("/observer/athletes/{id}", athleteId).with(organizer))
            .andExpect(status().isForbidden());
        mvc.perform(post("/admin/users/{id}/observer", observerId).with(admin).with(csrf()).param("enabled", "true"))
            .andExpect(redirectedUrl("/admin/users/" + observerId));
        mvc.perform(get("/observer/athletes").with(organizer).param("q", "Сергеева"))
            .andExpect(content().string(containsString("Анна Сергеева")))
            .andExpect(content().string(containsString("/profile-photos/" + athleteId)))
            .andExpect(content().string(org.hamcrest.Matchers.not(containsString(firstEmail))));
        mvc.perform(get("/profile-photos/{id}", athleteId).with(organizer))
            .andExpect(content().contentType(MediaType.IMAGE_JPEG));
        mvc.perform(get("/observer/athletes/{id}", athleteId).with(organizer))
            .andExpect(content().string(containsString("Первый разряд")));
        assertEquals(1L, jdbc.sql("SELECT COUNT(*) FROM sport_profile_views WHERE observer_id = :observer AND athlete_id = :athlete")
            .param("observer", observerId).param("athlete", athleteId).query(Long.class).single());
        mvc.perform(get("/admin/profile-views").with(organizer)).andExpect(status().isForbidden());
        mvc.perform(get("/admin/profile-views").with(admin))
            .andExpect(content().string(containsString("Анна Сергеева")));
        mvc.perform(get("/admin/users/{id}", athleteId).with(admin))
            .andExpect(content().string(containsString("/admin/profile-views?athleteId=" + athleteId)));
        long secondAthlete = accounts.findByEmail(secondEmail).orElseThrow().id();
        jdbc.sql("INSERT INTO sport_profile_views (observer_id, athlete_id) VALUES (:observer, :athlete)")
            .param("observer", observerId).param("athlete", secondAthlete).update();
        mvc.perform(get("/admin/profile-views").with(admin).param("athleteId", Long.toString(athleteId)))
            .andExpect(content().string(containsString("Анна Сергеева")))
            .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Олег Иванов"))));
        mvc.perform(get("/admin/profile-views").with(admin).param("athleteId", Long.toString(athleteId)).param("page", "2"))
            .andExpect(content().string(containsString("Просмотров на этой странице нет.")));
        mvc.perform(post("/admin/users/{id}/observer", observerId).with(admin).with(csrf()).param("enabled", "false"))
            .andExpect(redirectedUrl("/admin/users/" + observerId));
        mvc.perform(get("/observer/athletes/{id}", athleteId).with(organizer))
            .andExpect(status().isForbidden());
        mvc.perform(get("/profile-photos/{id}", athleteId).with(organizer)).andExpect(status().isNotFound());
        mvc.perform(post("/settings/photo/remove").with(athlete).with(csrf()))
            .andExpect(redirectedUrl("/settings"));
        mvc.perform(get("/profile-photos/{id}", athleteId).with(athlete)).andExpect(status().isNotFound());
        mvc.perform(post("/admin/users/{id}/organization-access", organizerAccount).with(admin).with(csrf())
                .param("organizationId", Long.toString(organization)).param("remove", "true"))
            .andExpect(flash().attribute("notice", "Доступ организатора отозван."));
        mvc.perform(get("/organizer/competitions").with(organizer)).andExpect(status().isForbidden());
    }
}
