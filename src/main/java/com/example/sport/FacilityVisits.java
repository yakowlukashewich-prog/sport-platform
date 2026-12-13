package com.example.sport;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

@Service
class FacilityVisits {
    private final JdbcClient jdbc;
    private final PointCredits credits;
    private final FacilityCheckIn checkIn;

    FacilityVisits(JdbcClient jdbc, PointCredits credits, FacilityCheckIn checkIn) {
        this.jdbc = jdbc;
        this.credits = credits;
        this.checkIn = checkIn;
    }

    List<Facility> facilities() {
        return jdbc.sql("SELECT id, name, latitude, longitude, city FROM facilities ORDER BY name")
            .query(Facility.class).list();
    }

    List<Facility> assignedFacilities(long staffId) {
        return jdbc.sql("""
                SELECT f.id, f.name, f.latitude, f.longitude, f.city FROM facilities f JOIN facility_access s ON s.facility_id = f.id
                WHERE s.account_id = :staff ORDER BY f.name
                """)
            .param("staff", staffId).query(Facility.class).list();
    }

    List<Long> directFacilityIds(long staffId) {
        return jdbc.sql("SELECT facility_id FROM facility_staff WHERE account_id = :staff")
            .param("staff", staffId).query(Long.class).list();
    }

    boolean createFacility(String name, BigDecimal latitude, BigDecimal longitude, String city) {
        try {
            jdbc.sql("INSERT INTO facilities (name, latitude, longitude, city) VALUES (:name, :latitude, :longitude, :city)")
                .param("name", name).param("latitude", latitude, java.sql.Types.DECIMAL)
                .param("longitude", longitude, java.sql.Types.DECIMAL).param("city", city, java.sql.Types.VARCHAR).update();
            return true;
        } catch (DuplicateKeyException exception) {
            return false;
        }
    }

    boolean setCity(long id, String city) {
        return jdbc.sql("UPDATE facilities SET city = :city WHERE id = :id")
            .param("id", id).param("city", city, java.sql.Types.VARCHAR).update() == 1;
    }

    boolean setLocation(long id, BigDecimal latitude, BigDecimal longitude) {
        return jdbc.sql("UPDATE facilities SET latitude = :latitude, longitude = :longitude WHERE id = :id")
            .param("id", id).param("latitude", latitude).param("longitude", longitude).update() == 1;
    }

    boolean assignStaff(long facilityId, long staffId) {
        try {
            return jdbc.sql("""
                    INSERT INTO facility_staff (facility_id, account_id)
                    SELECT id, :staff FROM facilities WHERE id = :facility
                    """).param("staff", staffId).param("facility", facilityId).update() == 1;
        } catch (DuplicateKeyException exception) {
            return true;
        }
    }

    void removeStaff(long facilityId, long staffId) {
        jdbc.sql("DELETE FROM facility_staff WHERE facility_id = :facility AND account_id = :staff")
            .param("facility", facilityId).param("staff", staffId).update();
    }

    List<Staff> staff() {
        return jdbc.sql("""
                SELECT f.id AS facility_id, f.name AS facility, a.full_name, a.email
                FROM facility_staff s JOIN facilities f ON f.id = s.facility_id
                JOIN accounts a ON a.id = s.account_id ORDER BY f.name, a.full_name, a.email
                """).query(Staff.class).list();
    }

    @Transactional
    RecordResult record(long facilityId, long staffId, long visitorId, LocalDate date, LocalDate awardedOn) {
        lockAccount(visitorId);
        var key = new GeneratedKeyHolder();
        try {
            int inserted = jdbc.sql("""
                    INSERT INTO facility_visits (facility_id, visitor_id, recorded_by, visited_on)
                    SELECT facility_id, :visitor, account_id, :visited
                    FROM facility_access WHERE facility_id = :facility AND account_id = :staff
                    """)
                .param("visitor", visitorId).param("visited", date).param("facility", facilityId).param("staff", staffId)
                .update(key, "id");
            if (inserted == 0) {
                return RecordResult.FORBIDDEN;
            }
        } catch (DuplicateKeyException exception) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            return RecordResult.DUPLICATE;
        }
        credits.awardVisit(visitorId, key.getKey().longValue(), awardedOn);
        spendVisit(facilityId, visitorId);
        return RecordResult.RECORDED;
    }

    @Transactional
    CheckInResult checkIn(java.util.UUID token, long visitor) {
        lockAccount(visitor);
        var now = java.time.OffsetDateTime.now(java.time.ZoneId.of("Europe/Minsk"));
        var facility = checkIn.find(token, now);
        if (facility.isEmpty()) return CheckInResult.EXPIRED;
        long id = facility.get().id();
        LocalDate today = now.toLocalDate();
        if (jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM facility_visits
                    WHERE facility_id = :facility AND visitor_id = :visitor AND visited_on = :today)
                """).param("facility", id).param("visitor", visitor).param("today", today).query(Boolean.class).single()) {
            return CheckInResult.ALREADY_REGISTERED;
        }
        if (!spendVisit(id, visitor)) return CheckInResult.NO_VISITS;
        var key = new GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO facility_visits (facility_id, visitor_id, visited_on) VALUES (:facility, :visitor, :today)
                """).param("facility", id).param("visitor", visitor).param("today", today).update(key, "id");
        credits.awardVisit(visitor, key.getKey().longValue(), today);
        return CheckInResult.ADMITTED;
    }

    private boolean spendVisit(long facility, long visitor) {
        return jdbc.sql("""
                UPDATE facility_subscriptions SET remaining_visits = remaining_visits - 1
                WHERE facility_id = :facility AND account_id = :visitor AND remaining_visits > 0
                """).param("facility", facility).param("visitor", visitor).update() == 1;
    }

    enum CheckInResult { ADMITTED, ALREADY_REGISTERED, NO_VISITS, EXPIRED }

    @Transactional
    boolean saveBenefits(long facility, long staff, long visitor, Integer remaining, Integer discount, LocalDate expiry) {
        lockAccount(visitor);
        if (!jdbc.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM facility_access WHERE facility_id = :facility AND account_id = :staff
                )
                """).param("facility", facility).param("staff", staff).query(Boolean.class).single()) {
            return false;
        }
        if (remaining != null) {
            int updated = jdbc.sql("""
                    UPDATE facility_subscriptions SET remaining_visits = :remaining
                    WHERE facility_id = :facility AND account_id = :visitor
                    """).param("facility", facility).param("visitor", visitor).param("remaining", remaining).update();
            if (updated == 0) {
                jdbc.sql("""
                        INSERT INTO facility_subscriptions (facility_id, account_id, remaining_visits)
                        VALUES (:facility, :visitor, :remaining)
                        """).param("facility", facility).param("visitor", visitor).param("remaining", remaining).update();
            }
        }
        if (discount != null) {
            int updated = jdbc.sql("""
                    UPDATE facility_discounts SET discount_percent = :discount, expires_on = :expiry
                    WHERE facility_id = :facility AND account_id = :visitor
                    """).param("facility", facility).param("visitor", visitor).param("discount", discount)
                .param("expiry", expiry).update();
            if (updated == 0) {
                jdbc.sql("""
                        INSERT INTO facility_discounts (facility_id, account_id, discount_percent, expires_on)
                        VALUES (:facility, :visitor, :discount, :expiry)
                        """).param("facility", facility).param("visitor", visitor).param("discount", discount)
                    .param("expiry", expiry).update();
            }
        }
        return true;
    }

    List<Visitor> visitors(long facility, long staff, String query) {
        return jdbc.sql("""
                WITH visits AS (
                    SELECT visitor_id, MAX(visited_on) AS last_visit, COUNT(*) AS visit_count
                    FROM facility_visits WHERE facility_id = :facility GROUP BY visitor_id
                ), visitor_ids AS (
                    SELECT visitor_id AS account_id FROM visits
                    UNION SELECT account_id FROM facility_subscriptions WHERE facility_id = :facility
                    UNION SELECT account_id FROM facility_discounts WHERE facility_id = :facility
                )
                SELECT a.id, a.full_name, a.email, v.last_visit, COALESCE(v.visit_count, 0) AS visit_count, s.remaining_visits
                FROM visitor_ids i JOIN accounts a ON a.id = i.account_id
                LEFT JOIN visits v ON v.visitor_id = a.id
                LEFT JOIN facility_subscriptions s ON s.facility_id = :facility AND s.account_id = a.id
                JOIN facility_access staff ON staff.facility_id = :facility AND staff.account_id = :staff
                WHERE LOWER(a.full_name) LIKE :pattern ESCAPE '!' OR LOWER(a.email) LIKE :pattern ESCAPE '!'
                ORDER BY a.full_name, a.id FETCH FIRST 100 ROWS ONLY
                """).param("facility", facility).param("staff", staff)
            .param("pattern", "%" + query.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%")
            .query(Visitor.class).list();
    }

    List<VisitorDiscount> visitorDiscounts(long facility, long staff, LocalDate today) {
        return jdbc.sql("""
                SELECT d.account_id, d.discount_percent, d.expires_on
                FROM facility_discounts d
                JOIN facility_access s ON s.facility_id = d.facility_id AND s.account_id = :staff
                WHERE d.facility_id = :facility AND d.expires_on > :today
                UNION ALL
                SELECT b.account_id, o.discount_percent, b.expires_on
                FROM purchased_bonuses b JOIN bonus_offers o ON o.id = b.offer_id
                JOIN facility_access s ON s.facility_id = o.facility_id AND s.account_id = :staff
                WHERE o.facility_id = :facility AND b.expires_on > :today AND b.used_on IS NULL
                ORDER BY expires_on
                """).param("facility", facility).param("staff", staff).param("today", today)
            .query(VisitorDiscount.class).list();
    }

    List<Subscription> subscriptions(long account) {
        return jdbc.sql("""
                SELECT f.name AS facility, s.remaining_visits
                FROM facility_subscriptions s JOIN facilities f ON f.id = s.facility_id
                WHERE s.account_id = :account ORDER BY f.name, f.id
                """).param("account", account).query(Subscription.class).list();
    }

    List<AssignedDiscount> assignedDiscounts(long account) {
        return jdbc.sql("""
                SELECT f.name AS facility, d.discount_percent, d.expires_on
                FROM facility_discounts d JOIN facilities f ON f.id = d.facility_id
                WHERE d.account_id = :account ORDER BY d.expires_on DESC, f.name, f.id
                """).param("account", account).query(AssignedDiscount.class).list();
    }

    private void lockAccount(long id) {
        jdbc.sql("SELECT id FROM accounts WHERE id = :id FOR UPDATE").param("id", id).query(Long.class).single();
    }

    List<Visit> history(long visitor, LocalDate from, LocalDate to, boolean ascending, boolean showPoints) {
        String order = ascending ? "ASC" : "DESC";
        String entries = showPoints ? """
                SELECT p.awarded_on AS entry_date, COALESCE(c.name, f.name) AS facility, p.points AS awarded_points,
                       p.id AS source_id, p.competition_id IS NOT NULL AS competition
                FROM point_credits p
                LEFT JOIN facility_visits v ON v.id = p.visit_id
                LEFT JOIN facilities f ON f.id = v.facility_id
                LEFT JOIN competitions c ON c.id = p.competition_id
                WHERE p.account_id = :visitor
                UNION ALL
                SELECT b.purchased_on, f.name, -o.cost, b.id, FALSE
                FROM purchased_bonuses b JOIN bonus_offers o ON o.id = b.offer_id
                JOIN facilities f ON f.id = o.facility_id
                WHERE b.account_id = :visitor
                """ : """
                SELECT v.visited_on AS entry_date, f.name AS facility, 0 AS awarded_points,
                       v.id AS source_id, FALSE AS competition
                FROM facility_visits v JOIN facilities f ON f.id = v.facility_id
                WHERE v.visitor_id = :visitor
                """;
        return jdbc.sql("""
                SELECT entry_date, facility, awarded_points, competition FROM (%s) AS entries
                WHERE entry_date BETWEEN :from AND :to
                ORDER BY entry_date %s, source_id %s, awarded_points DESC
                """.formatted(entries, order, order))
            .param("visitor", visitor).param("from", from).param("to", to).query(Visit.class).list();
    }

    Points points(long visitor, LocalDate today) {
        var available = credits.available(visitor, today);
        if (available.isEmpty()) {
            return new Points(0, null);
        }
        LocalDate firstExpiry = available.getFirst().expiresOn();
        long expiring = available.stream().takeWhile(credit -> credit.expiresOn().equals(firstExpiry))
            .mapToLong(PointCredits.Credit::remaining).sum();
        return new Points(available.stream().mapToLong(PointCredits.Credit::remaining).sum(),
            new Expiry(firstExpiry, expiring));
    }

    enum RecordResult { RECORDED, FORBIDDEN, DUPLICATE }

    List<Expiry> expiringSoon(long account, LocalDate today) {
        return credits.available(account, today).stream()
            .filter(credit -> !credit.expiresOn().isAfter(today.plusDays(7)))
            .collect(java.util.stream.Collectors.groupingBy(PointCredits.Credit::expiresOn, java.util.TreeMap::new,
                java.util.stream.Collectors.summingLong(PointCredits.Credit::remaining)))
            .entrySet().stream().map(entry -> new Expiry(entry.getKey(), entry.getValue())).toList();
    }

    record Facility(long id, String name, BigDecimal latitude, BigDecimal longitude, String city) {}
    record Visitor(long id, String fullName, String email, LocalDate lastVisit, long visitCount, Integer remainingVisits) {}
    record VisitorDiscount(long accountId, int discountPercent, LocalDate expiresOn) {}
    record Subscription(String facility, int remainingVisits) {}
    record AssignedDiscount(String facility, int discountPercent, LocalDate expiresOn) {}
    record Staff(long facilityId, String facility, String fullName, String email) {}
    record Visit(LocalDate entryDate, String facility, int awardedPoints, boolean competition) {}
    record Expiry(LocalDate expiresOn, long points) {}
    record Points(long balance, Expiry next) {}
}
