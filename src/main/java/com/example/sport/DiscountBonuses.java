package com.example.sport;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class DiscountBonuses {
    private static final String OFFERS = """
        SELECT o.id, f.id AS facility_id, f.name AS facility, f.latitude, f.longitude,
               o.discount_percent, o.cost, o.valid_days, o.active
        FROM bonus_offers o JOIN facilities f ON f.id = o.facility_id
        """;

    private static final String PURCHASES = """
        SELECT b.id, f.name AS facility, o.discount_percent, b.expires_on, b.used_on
        FROM purchased_bonuses b JOIN bonus_offers o ON o.id = b.offer_id
        JOIN facilities f ON f.id = o.facility_id
        """;

    private final JdbcClient jdbc;

    DiscountBonuses(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<Offer> catalog() {
        return jdbc.sql(OFFERS + " WHERE o.active ORDER BY f.name, o.cost, o.id")
            .query(Offer.class).list();
    }

    List<Offer> staffOffers(long staff) {
        return jdbc.sql(OFFERS + """
             JOIN facility_staff s ON s.facility_id = f.id
             WHERE s.account_id = :staff ORDER BY f.name, o.id DESC
            """).param("staff", staff).query(Offer.class).list();
    }

    boolean create(long facility, long staff, int discount, int cost, int days) {
        return jdbc.sql("""
                INSERT INTO bonus_offers (facility_id, discount_percent, cost, valid_days)
                SELECT facility_id, :discount, :cost, :days FROM facility_staff
                WHERE facility_id = :facility AND account_id = :staff
                """).param("facility", facility).param("staff", staff).param("discount", discount)
            .param("cost", cost).param("days", days).update() == 1;
    }

    boolean disable(long offer, long staff) {
        return jdbc.sql("""
                UPDATE bonus_offers SET active = FALSE WHERE id = :offer AND EXISTS (
                    SELECT 1 FROM facility_staff s
                    WHERE s.facility_id = bonus_offers.facility_id AND s.account_id = :staff
                )
                """).param("offer", offer).param("staff", staff).update() == 1;
    }

    @Transactional
    PurchaseResult buy(long offerId, long account, LocalDate today) {
        jdbc.sql("SELECT id FROM accounts WHERE id = :id FOR UPDATE")
            .param("id", account).query(Long.class).single();
        Offer offer = jdbc.sql(OFFERS + " WHERE o.id = :id AND o.active FOR UPDATE")
            .param("id", offerId).query(Offer.class).optional().orElse(null);
        if (offer == null) {
            return PurchaseResult.UNAVAILABLE;
        }

        List<Credit> credits = jdbc.sql("""
                SELECT v.id, v.awarded_points - COALESCE(SUM(s.points), 0) AS remaining
                FROM facility_visits v LEFT JOIN bonus_point_spends s ON s.visit_id = v.id
                WHERE v.visitor_id = :account AND v.expires_on > :today
                GROUP BY v.id, v.awarded_points, v.expires_on
                HAVING v.awarded_points > COALESCE(SUM(s.points), 0)
                ORDER BY v.expires_on, v.id
                """).param("account", account).param("today", today).query(Credit.class).list();
        if (credits.stream().mapToLong(Credit::remaining).sum() < offer.cost()) {
            return PurchaseResult.INSUFFICIENT;
        }

        var key = new org.springframework.jdbc.support.GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO purchased_bonuses (offer_id, account_id, purchased_on, expires_on)
                VALUES (:offer, :account, :today, :expiry)
                """).param("offer", offerId).param("account", account).param("today", today)
            .param("expiry", today.plusDays(offer.validDays())).update(key, "id");
        long purchase = key.getKey().longValue();

        int remaining = offer.cost();
        for (Credit credit : credits) {
            int spend = Math.min(credit.remaining(), remaining);
            jdbc.sql("INSERT INTO bonus_point_spends (bonus_id, visit_id, points) VALUES (:bonus, :visit, :points)")
                .param("bonus", purchase).param("visit", credit.id()).param("points", spend).update();
            remaining -= spend;
            if (remaining == 0) {
                break;
            }
        }
        return PurchaseResult.PURCHASED;
    }

    List<Bonus> userBonuses(long account) {
        return jdbc.sql(PURCHASES + " WHERE b.account_id = :account ORDER BY b.id DESC")
            .param("account", account).query(Bonus.class).list();
    }

    List<Bonus> redeemable(long staff, long visitor, LocalDate today) {
        return jdbc.sql(PURCHASES + """
             JOIN facility_staff s ON s.facility_id = f.id
             WHERE s.account_id = :staff AND b.account_id = :visitor
               AND b.used_on IS NULL AND b.expires_on > :today ORDER BY b.expires_on, b.id
            """).param("staff", staff).param("visitor", visitor).param("today", today).query(Bonus.class).list();
    }

    boolean redeem(long bonus, long staff, LocalDate today) {
        return jdbc.sql("""
                UPDATE purchased_bonuses SET used_on = :today
                WHERE id = :bonus AND used_on IS NULL AND expires_on > :today AND EXISTS (
                    SELECT 1 FROM bonus_offers o JOIN facility_staff s ON s.facility_id = o.facility_id
                    WHERE o.id = purchased_bonuses.offer_id AND s.account_id = :staff
                )
                """).param("today", today).param("bonus", bonus).param("staff", staff).update() == 1;
    }

    enum PurchaseResult { PURCHASED, UNAVAILABLE, INSUFFICIENT }

    record Offer(long id, long facilityId, String facility, BigDecimal latitude, BigDecimal longitude,
                 int discountPercent, int cost, int validDays, boolean active) {}
    record Credit(long id, int remaining) {}
    record Bonus(long id, String facility, int discountPercent, LocalDate expiresOn, LocalDate usedOn) {
        public String status(LocalDate today) {
            if (usedOn != null) {
                return "Использована";
            }
            return expiresOn.isAfter(today) ? "Активна" : "Срок истёк";
        }
    }
}
