package com.example.sport;

import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
class PointCredits {
    private static final int VISIT_POINTS = 1;
    private static final int COMPETITION_POINTS = 1;

    private final JdbcClient jdbc;

    PointCredits(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void awardVisit(long visitor, long visit, LocalDate date) {
        award(visitor, visit, null, date, VISIT_POINTS);
    }

    void awardCompetition(long participant, long competition, LocalDate date) {
        award(participant, null, competition, date, COMPETITION_POINTS);
    }

    private void award(long account, Long visit, Long competition, LocalDate date, int points) {
        jdbc.sql("""
                INSERT INTO point_credits (account_id, visit_id, competition_id, awarded_on, expires_on, points)
                VALUES (:account, :visit, :competition, :date, :expiry, :points)
                """)
            .param("account", account).param("visit", visit, java.sql.Types.BIGINT)
            .param("competition", competition, java.sql.Types.BIGINT).param("date", date)
            .param("expiry", date.plusMonths(3)).param("points", points).update();
    }

    List<Credit> available(long account, LocalDate today) {
        return jdbc.sql("""
                SELECT c.id, c.expires_on, c.points - COALESCE(SUM(s.points), 0) AS remaining
                FROM point_credits c LEFT JOIN point_spends s ON s.credit_id = c.id
                WHERE c.account_id = :account AND c.expires_on > :today
                GROUP BY c.id, c.expires_on, c.points
                HAVING c.points > COALESCE(SUM(s.points), 0)
                ORDER BY c.expires_on, c.id
                """).param("account", account).param("today", today).query(Credit.class).list();
    }

    void spend(long bonus, long credit, int points) {
        jdbc.sql("INSERT INTO point_spends (bonus_id, credit_id, points) VALUES (:bonus, :credit, :points)")
            .param("bonus", bonus).param("credit", credit).param("points", points).update();
    }

    record Credit(long id, LocalDate expiresOn, int remaining) {}
}
