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
        SELECT o.id, f.id AS facility_id, f.name AS facility, f.latitude, f.longitude, f.city,
               o.discount_percent, o.cost, o.valid_days, o.active
        FROM bonus_offers o JOIN facilities f ON f.id = o.facility_id
        """;

    private static final String PURCHASES = """
        SELECT b.id, f.name AS facility, o.discount_percent, b.expires_on, b.used_on
        FROM purchased_bonuses b JOIN bonus_offers o ON o.id = b.offer_id
        JOIN facilities f ON f.id = o.facility_id
        """;

    private final JdbcClient jdbc;
    private final PointCredits pointCredits;

    DiscountBonuses(JdbcClient jdbc, PointCredits pointCredits) {
        this.jdbc = jdbc;
        this.pointCredits = pointCredits;
    }

    List<Offer> catalog(String city) {
        return jdbc.sql(OFFERS + """
             WHERE o.active AND (:city = '' OR LOWER(f.city) = LOWER(:city))
             ORDER BY f.name, o.cost, o.id
            """).param("city", city).query(Offer.class).list();
    }

    List<String> catalogCities() {
        return jdbc.sql("""
                SELECT MIN(f.city) FROM facilities f
                WHERE f.city IS NOT NULL AND EXISTS (
                    SELECT 1 FROM bonus_offers o WHERE o.facility_id = f.id AND o.active
                )
                GROUP BY LOWER(f.city) ORDER BY LOWER(f.city)
                """).query(String.class).list();
    }

    List<Offer> staffOffers(long staff) {
        return jdbc.sql(OFFERS + """
             JOIN facility_access s ON s.facility_id = f.id
             WHERE s.account_id = :staff ORDER BY f.name, o.id DESC
            """).param("staff", staff).query(Offer.class).list();
    }

    boolean create(long facility, long staff, int discount, int cost, int days) {
        return jdbc.sql("""
                INSERT INTO bonus_offers (facility_id, discount_percent, cost, valid_days)
                SELECT facility_id, :discount, :cost, :days FROM facility_access
                WHERE facility_id = :facility AND account_id = :staff
                """).param("facility", facility).param("staff", staff).param("discount", discount)
            .param("cost", cost).param("days", days).update() == 1;
    }

    boolean disable(long offer, long staff) {
        return jdbc.sql("""
                UPDATE bonus_offers SET active = FALSE WHERE id = :offer AND EXISTS (
                    SELECT 1 FROM facility_access s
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

        var credits = pointCredits.available(account, today);
        if (credits.stream().mapToLong(PointCredits.Credit::remaining).sum() < offer.cost()) {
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
        for (var credit : credits) {
            int spend = Math.min(credit.remaining(), remaining);
            pointCredits.spend(purchase, credit.id(), spend);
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
             JOIN facility_access s ON s.facility_id = f.id
             WHERE s.account_id = :staff AND b.account_id = :visitor
               AND b.used_on IS NULL AND b.expires_on > :today ORDER BY b.expires_on, b.id
            """).param("staff", staff).param("visitor", visitor).param("today", today).query(Bonus.class).list();
    }

    boolean redeem(long bonus, long staff, LocalDate today) {
        return jdbc.sql("""
                UPDATE purchased_bonuses SET used_on = :today
                WHERE id = :bonus AND used_on IS NULL AND expires_on > :today AND EXISTS (
                    SELECT 1 FROM bonus_offers o JOIN facility_access s ON s.facility_id = o.facility_id
                    WHERE o.id = purchased_bonuses.offer_id AND s.account_id = :staff
                )
                """).param("today", today).param("bonus", bonus).param("staff", staff).update() == 1;
    }

    enum PurchaseResult { PURCHASED, UNAVAILABLE, INSUFFICIENT }

    record Offer(long id, long facilityId, String facility, BigDecimal latitude, BigDecimal longitude, String city,
                 int discountPercent, int cost, int validDays, boolean active) {}
    record Bonus(long id, String facility, int discountPercent, LocalDate expiresOn, LocalDate usedOn) {
        public String status(LocalDate today) {
            if (usedOn != null) {
                return "Использована";
            }
            return expiresOn.isAfter(today) ? "Активна" : "Срок истёк";
        }
    }
}
