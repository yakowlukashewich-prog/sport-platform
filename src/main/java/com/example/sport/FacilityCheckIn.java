package com.example.sport;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class FacilityCheckIn {
    private static final ZoneId MINSK = ZoneId.of("Europe/Minsk");
    private final JdbcClient jdbc;

    FacilityCheckIn(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    String code(long facility, long operator, boolean admin) {
        if (jdbc.sql("SELECT id FROM facilities WHERE id = :id FOR UPDATE").param("id", facility)
                .query(Long.class).optional().isEmpty()) return null;
        if (!admin && !jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM facility_access WHERE facility_id = :facility AND account_id = :operator)
                """).param("facility", facility).param("operator", operator).query(Boolean.class).single()) return null;
        OffsetDateTime now = OffsetDateTime.now(MINSK);
        OffsetDateTime expiry = now.truncatedTo(ChronoUnit.MINUTES).plusMinutes(2);
        jdbc.sql("DELETE FROM facility_checkin_codes WHERE facility_id = :facility AND expires_at <= :now")
            .param("facility", facility).param("now", now).update();
        return jdbc.sql("SELECT token FROM facility_checkin_codes WHERE facility_id = :facility AND expires_at = :expiry")
            .param("facility", facility).param("expiry", expiry).query(String.class).optional().orElseGet(() -> {
                String token = UUID.randomUUID().toString();
                jdbc.sql("INSERT INTO facility_checkin_codes (facility_id, expires_at, token) VALUES (:facility, :expiry, :token)")
                    .param("facility", facility).param("expiry", expiry).param("token", token).update();
                return token;
            });
    }

    Optional<Facility> find(UUID token, OffsetDateTime now) {
        return jdbc.sql("""
                SELECT f.id, f.name FROM facility_checkin_codes c JOIN facilities f ON f.id = c.facility_id
                WHERE c.token = :token AND c.expires_at > :now
                """).param("token", token.toString()).param("now", now).query(Facility.class).optional();
    }

    record Facility(long id, String name) {}
}
