package com.example.sport;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
class FacilityVisits {
    private static final int VISIT_POINTS = 1;
    private final JdbcClient jdbc;

    FacilityVisits(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<Facility> facilities() {
        return jdbc.sql("SELECT id, name, latitude, longitude FROM facilities ORDER BY name")
            .query(Facility.class).list();
    }

    List<Facility> assignedFacilities(long staffId) {
        return jdbc.sql("""
                SELECT f.id, f.name, f.latitude, f.longitude FROM facilities f JOIN facility_staff s ON s.facility_id = f.id
                WHERE s.account_id = :staff ORDER BY f.name
                """)
            .param("staff", staffId).query(Facility.class).list();
    }

    boolean createFacility(String name, BigDecimal latitude, BigDecimal longitude) {
        try {
            jdbc.sql("INSERT INTO facilities (name, latitude, longitude) VALUES (:name, :latitude, :longitude)")
                .param("name", name).param("latitude", latitude, java.sql.Types.DECIMAL)
                .param("longitude", longitude, java.sql.Types.DECIMAL).update();
            return true;
        } catch (DuplicateKeyException exception) {
            return false;
        }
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

    RecordResult record(long facilityId, long staffId, long visitorId, LocalDate date, LocalDate awardedOn) {
        try {
            int inserted = jdbc.sql("""
                    INSERT INTO facility_visits
                        (facility_id, visitor_id, recorded_by, visited_on, awarded_on, awarded_points, expires_on)
                    SELECT facility_id, :visitor, account_id, :visited, :awarded, :points, :expires
                    FROM facility_staff WHERE facility_id = :facility AND account_id = :staff
                    """)
                .param("visitor", visitorId).param("visited", date).param("awarded", awardedOn).param("points", VISIT_POINTS)
                .param("expires", awardedOn.plusMonths(3)).param("facility", facilityId).param("staff", staffId).update();
            return inserted == 1 ? RecordResult.RECORDED : RecordResult.FORBIDDEN;
        } catch (DuplicateKeyException exception) {
            return RecordResult.DUPLICATE;
        }
    }

    List<Visit> history(long visitor, LocalDate from, LocalDate to, boolean ascending, boolean showPoints) {
        String order = ascending ? "ASC" : "DESC";
        String entries = showPoints ? """
                SELECT v.awarded_on AS entry_date, f.name AS facility, v.awarded_points AS awarded_points,
                       v.id AS source_id
                FROM facility_visits v JOIN facilities f ON f.id = v.facility_id
                WHERE v.visitor_id = :visitor
                UNION ALL
                SELECT b.purchased_on, f.name, -o.cost, b.id
                FROM purchased_bonuses b JOIN bonus_offers o ON o.id = b.offer_id
                JOIN facilities f ON f.id = o.facility_id
                WHERE b.account_id = :visitor
                """ : """
                SELECT v.visited_on AS entry_date, f.name AS facility, v.awarded_points AS awarded_points,
                       v.id AS source_id
                FROM facility_visits v JOIN facilities f ON f.id = v.facility_id
                WHERE v.visitor_id = :visitor
                """;
        return jdbc.sql("""
                SELECT entry_date, facility, awarded_points FROM (%s) AS entries
                WHERE entry_date BETWEEN :from AND :to
                ORDER BY entry_date %s, source_id %s, awarded_points DESC
                """.formatted(entries, order, order))
            .param("visitor", visitor).param("from", from).param("to", to).query(Visit.class).list();
    }

    Points points(long visitor, LocalDate today) {
        List<Expiry> expiries = jdbc.sql("""
                SELECT v.expires_on, SUM(v.awarded_points - COALESCE(spent.points, 0)) AS points
                FROM facility_visits v LEFT JOIN (
                    SELECT visit_id, SUM(points) AS points FROM bonus_point_spends GROUP BY visit_id
                ) spent ON spent.visit_id = v.id
                WHERE v.visitor_id = :visitor AND v.expires_on > :today
                GROUP BY v.expires_on
                HAVING SUM(v.awarded_points - COALESCE(spent.points, 0)) > 0
                ORDER BY v.expires_on
                """).param("visitor", visitor).param("today", today).query(Expiry.class).list();
        return new Points(expiries.stream().mapToLong(Expiry::points).sum(),
            expiries.isEmpty() ? null : expiries.getFirst());
    }

    enum RecordResult { RECORDED, FORBIDDEN, DUPLICATE }

    record Facility(long id, String name, BigDecimal latitude, BigDecimal longitude) {}
    record Staff(long facilityId, String facility, String fullName, String email) {}
    record Visit(LocalDate entryDate, String facility, int awardedPoints) {}
    record Expiry(LocalDate expiresOn, long points) {}
    record Points(long balance, Expiry next) {}
}
