package com.example.sport;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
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

    @Test
    void visitorCanRegisterAndSignInAsAmateur() throws Exception {
        mvc.perform(get("/login")).andExpect(status().isOk());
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
        mvc.perform(post("/admin/facilities/staff").with(admin).with(csrf())
                .param("facilityId", Long.toString(poolId)).param("email", staffEmail))
            .andExpect(redirectedUrl("/admin/facilities"));
        mvc.perform(get("/admin/facilities").with(admin))
            .andExpect(content().string(containsString(staffEmail)))
            .andExpect(content().string(containsString("data-latitude=\"53.912345\"")))
            .andExpect(content().string(containsString("/facility-map.js")));
        mvc.perform(get("/staff/visits").with(staff))
            .andExpect(content().string(containsString("Бассейн")));
        mvc.perform(post("/staff/visits").with(staff).with(csrf())
                .param("facilityId", Long.toString(stadiumId)).param("email", visitorEmail).param("date", today.toString()))
            .andExpect(status().isForbidden());
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(post("/staff/visits").with(staff).with(csrf())
                    .param("facilityId", Long.toString(poolId)).param("email", visitorEmail).param("date", today.minusDays(1).toString()))
                .andExpect(redirectedUrl("/staff/visits"));
        }
        long visitorId = accounts.findByEmail(visitorEmail).orElseThrow().id();
        long staffId = accounts.findByEmail(staffEmail).orElseThrow().id();
        LocalDate past = today.minusMonths(4);
        assertEquals(FacilityVisits.RecordResult.RECORDED, visits.record(poolId, staffId, visitorId, past, past));
        assertEquals(0, visits.points(visitorId, today.plusMonths(3)).balance());
        mvc.perform(get("/points").with(visitor).param("from", today.toString()))
            .andExpect(content().string(containsString("<strong>1</strong>")))
            .andExpect(content().string(containsString("Бассейн")));
        mvc.perform(get("/activity/calendar").with(visitor).param("month", YearMonth.from(today.minusDays(1)).toString()))
            .andExpect(status().isOk())
            .andExpect(content().string(containsString("Посещение ФОК «Бассейн»")));
        mvc.perform(get("/activity").with(staff))
            .andExpect(content().string(containsString("За этот период записей нет.")));
        mvc.perform(post("/admin/facilities/staff").with(admin).with(csrf())
                .param("facilityId", Long.toString(poolId)).param("email", staffEmail).param("remove", "true"))
            .andExpect(redirectedUrl("/admin/facilities"));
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
                .param("name", "Фитнес-центр").param("latitude", "53.902500").param("longitude", "27.561400"))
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
        mvc.perform(get("/bonuses/catalog").with(buyer))
            .andExpect(content().string(containsString("Фитнес-центр")))
            .andExpect(content().string(containsString("data-offer-facility=\"" + facilityId + "\"")))
            .andExpect(content().string(containsString("data-latitude=\"53.902500\"")));
        mvc.perform(post("/bonuses/catalog/{offer}/buy", offer).with(buyer).with(csrf()))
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
        mvc.perform(get("/staff/bonuses/redeem").with(staff).param("email", buyerEmail))
            .andExpect(content().string(containsString("Покупатель")));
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
        long organization = competitions.organizations().getFirst().id();
        mvc.perform(post("/admin/organizations/staff").with(admin).with(csrf())
                .param("organizationId", Long.toString(organization)).param("email", organizerEmail))
            .andExpect(flash().attribute("notice", "Доступ организатора открыт."));
        mvc.perform(get("/admin/organizations").with(admin))
            .andExpect(content().string(containsString(organizerEmail)));
        mvc.perform(get("/organizer/competitions/new").with(organizer))
            .andExpect(content().string(containsString("Лига бега")));
        var submission = post("/organizer/competitions").with(csrf())
            .param("organizationId", Long.toString(organization)).param("sport", "Лёгкая атлетика")
            .param("name", "Забег на стадионе").param("venue", "Стадион").param("heldOn", date.toString())
            .param("email", firstEmail, secondEmail).param("result", "12,4 секунды", "13,6 секунды")
            .param("place", "1", "2").param("distinction", "Первый разряд", "");
        mvc.perform(submission.with(athlete)).andExpect(status().isForbidden());
        mvc.perform(submission.with(organizer)).andExpect(redirectedUrl("/organizer/competitions"));

        var events = competitions.organizedEvents(accounts.findByEmail(organizerEmail).orElseThrow().id());
        assertEquals(1, events.size());
        long event = events.getFirst().id();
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
        mvc.perform(post("/admin/organizations/staff").with(admin).with(csrf())
                .param("organizationId", Long.toString(organization)).param("email", organizerEmail).param("remove", "true"))
            .andExpect(flash().attribute("notice", "Доступ организатора отозван."));
        mvc.perform(get("/organizer/competitions").with(organizer)).andExpect(status().isForbidden());
    }
}
