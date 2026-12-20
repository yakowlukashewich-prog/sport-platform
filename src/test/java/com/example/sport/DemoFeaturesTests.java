package com.example.sport;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:demo-features", "sport.demo.enabled=true"})
@AutoConfigureMockMvc
class DemoFeaturesTests {
    @Autowired MockMvc mvc;

    @Test
    void visitorDashboardAndAchievements() throws Exception {
        mvc.perform(get("/achievements")).andExpect(status().is3xxRedirection());
        var session = login("visitor");
        mvc.perform(get("/").session(session)).andExpect(content().string(containsString("/achievements")));
        mvc.perform(get("/achievements").session(session))
            .andExpect(content().string(containsString("dashboard-nav")))
            .andExpect(content().string(containsString("href=\"/settings\"")))
            .andExpect(content().string(org.hamcrest.Matchers.not(containsString("/admin/users"))));
        var summary = summary(session);
        assertTrue(summary.streak() >= 12);
        assertTrue(summary.bestStreak() >= summary.streak());
        assertEquals(11, summary.badges().size());
        assertEquals(371, summary.heatmap().size());
        assertEquals(summary.totalVisits(), summary.heatmap().stream().mapToInt(Gamification.HeatCell::count).sum());
        assertEquals(12, summary.weekCounts().size());
        assertEquals(12, summary.monthPoints().size());
        assertEquals(summary.earnedPoints(), summary.monthPoints().stream().mapToLong(Long::longValue).sum());
        assertTrue(summary.badges().stream().anyMatch(b -> b.title().equals("Пьедестал") && b.earned()));
        assertNotNull(summary.nextGoal());
    }

    @Test
    void staffDoesNotSeeVisitorHistory() throws Exception {
        var summary = summary(login("staff"));
        assertEquals(0, summary.totalVisits());
        assertEquals(0, summary.streak());
        assertTrue(summary.badges().stream().noneMatch(Gamification.Badge::earned));
    }

    private MockHttpSession login(String role) throws Exception {
        return (MockHttpSession) mvc.perform(get("/demo").param("role", role))
            .andExpect(redirectedUrl("/")).andReturn().getRequest().getSession(false);
    }

    private Gamification.Summary summary(MockHttpSession session) throws Exception {
        return (Gamification.Summary) mvc.perform(get("/achievements").session(session))
            .andExpect(status().isOk())
            .andExpect(content().string(containsString("chart-weeks")))
            .andExpect(content().string(containsString("chart-months")))
            .andReturn().getModelAndView().getModel().get("summary");
    }
}
