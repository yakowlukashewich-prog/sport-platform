package com.example.sport;

import java.util.List;
import java.time.OffsetDateTime;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
class ProfileDirectory {
    private final JdbcClient jdbc;

    ProfileDirectory(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<Person> search(String query, boolean athletesOnly) {
        String condition = athletesOnly
            ? "AND EXISTS (SELECT 1 FROM competition_results r WHERE r.account_id = a.id)"
            : "";
        return jdbc.sql("""
                SELECT a.id, a.full_name,
                       CASE WHEN :athletesOnly THEN '' ELSE a.email END AS email,
                       EXISTS (SELECT 1 FROM profile_photos p WHERE p.account_id = a.id) AS has_photo
                FROM accounts a
                WHERE (LOWER(a.full_name) LIKE :pattern ESCAPE '!'
                   OR (:searchEmail AND LOWER(a.email) LIKE :pattern ESCAPE '!')) %s
                ORDER BY a.full_name, a.id FETCH FIRST 100 ROWS ONLY
                """.formatted(condition))
            .param("athletesOnly", athletesOnly).param("searchEmail", !athletesOnly)
            .param("pattern", "%" + query.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%")
            .query(Person.class).list();
    }

    boolean isObserver(long account) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM observer_access WHERE account_id = :id)")
            .param("id", account).query(Boolean.class).single();
    }

    boolean isDirectObserver(long account) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM profile_observers WHERE account_id = :id)")
            .param("id", account).query(Boolean.class).single();
    }

    void setObserver(long account, boolean enabled) {
        if (!enabled) {
            jdbc.sql("DELETE FROM profile_observers WHERE account_id = :id").param("id", account).update();
            return;
        }
        try {
            jdbc.sql("INSERT INTO profile_observers (account_id) VALUES (:id)").param("id", account).update();
        } catch (DuplicateKeyException ignored) {
            // Access was already granted.
        }
    }

    boolean logView(long observer, long athlete) {
        return jdbc.sql("""
                INSERT INTO sport_profile_views (observer_id, athlete_id)
                SELECT account_id, :athlete FROM observer_access WHERE account_id = :observer
                """).param("observer", observer).param("athlete", athlete).update() == 1;
    }

    List<ProfileView> profileViews(Long athleteId, long offset, int limit) {
        return jdbc.sql("""
                SELECT v.viewed_at, v.observer_id, observer.full_name AS observer_name,
                       v.athlete_id, athlete.full_name AS athlete_name
                FROM sport_profile_views v
                JOIN accounts observer ON observer.id = v.observer_id
                JOIN accounts athlete ON athlete.id = v.athlete_id
                WHERE (:athleteId IS NULL OR v.athlete_id = :athleteId)
                ORDER BY v.viewed_at DESC, v.id DESC
                OFFSET :offset ROWS FETCH NEXT :limit ROWS ONLY
                """)
            .param("athleteId", athleteId, java.sql.Types.BIGINT).param("offset", offset).param("limit", limit)
            .query(ProfileView.class).list();
    }

    record Person(long id, String fullName, String email, boolean hasPhoto) {}
    record ProfileView(OffsetDateTime viewedAt, long observerId, String observerName, long athleteId, String athleteName) {}
}
