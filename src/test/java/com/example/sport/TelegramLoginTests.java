package com.example.sport;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;

import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
    "SPORT_ADMIN_EMAIL=admin@example.org", "SPORT_ADMIN_PASSWORD=Integration-Only-42",
    "sport.telegram.enabled=true", "sport.telegram.polling=false",
    "sport.telegram.bot-username=TestSportBot",
    "spring.datasource.url=jdbc:h2:mem:telegram-tests;DB_CLOSE_DELAY=-1"
})
@AutoConfigureMockMvc
class TelegramLoginTests {
    @Autowired MockMvc mvc;
    @Autowired TelegramTickets tickets;
    @Autowired AccountRepository accounts;
    @Autowired PasswordEncoder passwords;


    @Test
    void telegramLoginThroughApprovedTicket() throws Exception {
        mvc.perform(get("/settings/telegram")).andExpect(status().is3xxRedirection());

        var page = mvc.perform(get("/telegram/login"))
            .andExpect(status().isOk())
            .andExpect(content().string(containsString("t.me/TestSportBot"))).andReturn();
        var browser = (MockHttpSession) page.getRequest().getSession();
        String token = (String) page.getModelAndView().getModel().get("token");
        mvc.perform(get("/telegram/login/{t}/status", token).session(browser))
            .andExpect(content().string(containsString("pending")));

        long id = accounts.saveAndFlush(new Account("Телеграм Гость", "tg@example.org",
            passwords.encode("Example-Secret-42"))).id();
        String link = tickets.create("link", id);
        assertTrue(tickets.link(link, 777001).contains("Готово"));
        assertTrue(tickets.link(link, 777002).contains("устарела"));
        assertTrue(tickets.link(tickets.create("link", id), 777002).contains("уже привязан"));
        assertTrue(tickets.approveLogin(token, 777001).contains("подтверждён"));

        mvc.perform(get("/telegram/login/{t}/status", token).session(browser))
            .andExpect(content().string(containsString("approved")));
        mvc.perform(get("/telegram/login/{t}/complete", token)).andExpect(status().isGone());
        var result = mvc.perform(get("/telegram/login/{t}/complete", token).session(browser))
            .andExpect(redirectedUrl("/")).andReturn();
        var session = (MockHttpSession) result.getRequest().getSession(false);
        assertNotNull(session);
        mvc.perform(get("/settings/telegram").session(session))
            .andExpect(content().string(containsString("Отвязать Telegram")));
        String pending = tickets.create("login", null);
        tickets.approveLogin(pending, 777001);
        tickets.unlink(id);
        assertTrue(tickets.consumeLogin(pending).isEmpty());
        assertTrue(accounts.findByTelegramId(777001).isEmpty());
        mvc.perform(get("/").session(session))
            .andExpect(content().string(containsString("Телеграм Гость")));
        mvc.perform(get("/telegram/login/{t}/complete", token)).andExpect(status().isGone());
    }
}
