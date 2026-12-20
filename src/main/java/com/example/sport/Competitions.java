package com.example.sport;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class Competitions {
    private final JdbcClient jdbc;
    private final PointCredits credits;

    Competitions(JdbcClient jdbc, PointCredits credits) {
        this.jdbc = jdbc;
        this.credits = credits;
    }

    List<Organization> organizations() {
        return jdbc.sql("SELECT id, name FROM sport_organizations ORDER BY name").query(Organization.class).list();
    }

    List<Organization> assignedOrganizations(long account) {
        return jdbc.sql("""
                SELECT o.id, o.name FROM sport_organizations o JOIN organization_access s ON s.organization_id = o.id
                WHERE s.account_id = :account ORDER BY o.name
                """).param("account", account).query(Organization.class).list();
    }

    List<Long> directOrganizationIds(long account) {
        return jdbc.sql("SELECT organization_id FROM organization_staff WHERE account_id = :account")
            .param("account", account).query(Long.class).list();
    }

    boolean createOrganization(String name) {
        try {
            return jdbc.sql("INSERT INTO sport_organizations (name) VALUES (:name)").param("name", name).update() == 1;
        } catch (DuplicateKeyException exception) {
            return false;
        }
    }

    boolean changeMembership(long organization, long account, boolean remove) {
        if (remove) {
            return jdbc.sql("DELETE FROM organization_staff WHERE organization_id = :organization AND account_id = :account")
                .param("organization", organization).param("account", account).update() == 1;
        }
        try {
            return jdbc.sql("""
                    INSERT INTO organization_staff (organization_id, account_id)
                    SELECT id, :account FROM sport_organizations WHERE id = :organization
                    """).param("organization", organization).param("account", account).update() == 1;
        } catch (DuplicateKeyException exception) {
            return true;
        }
    }

    List<Membership> memberships() {
        return jdbc.sql("""
                SELECT o.id AS organization_id, o.name AS organization, a.id AS account_id, a.full_name, a.email
                FROM organization_staff s JOIN sport_organizations o ON o.id = s.organization_id
                JOIN accounts a ON a.id = s.account_id ORDER BY o.name, a.full_name, a.email
                """).query(Membership.class).list();
    }

    @Transactional
    OptionalLong publish(long organization, long staff, UUID token, String sport, String name, String venue,
                         LocalDate heldOn, LocalDate awardedOn, List<Submission> results) {
        var key = new GeneratedKeyHolder();
        int inserted = jdbc.sql("""
                INSERT INTO competitions (organization_id, submission_token, sport, name, venue, held_on)
                SELECT organization_id, :token, :sport, :name, :venue, :heldOn
                FROM organization_access WHERE organization_id = :organization AND account_id = :staff
                """).param("token", token).param("sport", sport).param("name", name).param("venue", venue).param("heldOn", heldOn)
            .param("organization", organization).param("staff", staff).update(key, "id");
        if (inserted == 0) {
            return OptionalLong.empty();
        }
        long competition = key.getKey().longValue();
        for (Submission result : results.stream().sorted(java.util.Comparator.comparingLong(Submission::account)).toList()) {
            jdbc.sql("""
                    INSERT INTO competition_results (competition_id, account_id, result, place, distinction)
                    VALUES (:competition, :account, :result, :place, :distinction)
                    """).param("competition", competition).param("account", result.account())
                .param("result", result.result()).param("place", result.place())
                .param("distinction", result.distinction()).update();
            credits.awardCompetition(result.account(), competition, awardedOn);
        }
        return OptionalLong.of(competition);
    }

    Optional<Long> publishedSubmission(long organization, long staff, UUID token) {
        return jdbc.sql("""
                SELECT c.id FROM competitions c JOIN organization_access s ON s.organization_id = c.organization_id
                WHERE c.organization_id = :organization AND s.account_id = :staff AND c.submission_token = :token
                """).param("organization", organization).param("staff", staff).param("token", token)
            .query(Long.class).optional();
    }

    List<Event> organizedEvents(long staff) {
        return jdbc.sql("""
                SELECT c.id, c.sport, c.name, c.venue, c.held_on, o.name AS organization
                FROM competitions c JOIN sport_organizations o ON o.id = c.organization_id
                JOIN organization_access s ON s.organization_id = c.organization_id
                WHERE s.account_id = :staff ORDER BY c.held_on DESC, c.id DESC
                """).param("staff", staff).query(Event.class).list();
    }

    Optional<Event> organizedEvent(long staff, long event) {
        return jdbc.sql("""
                SELECT c.id, c.sport, c.name, c.venue, c.held_on, o.name AS organization
                FROM competitions c JOIN sport_organizations o ON o.id = c.organization_id
                JOIN organization_access s ON s.organization_id = c.organization_id
                WHERE s.account_id = :staff AND c.id = :event
                """).param("staff", staff).param("event", event).query(Event.class).optional();
    }

    List<Participant> participants(long staff, long event) {
        return jdbc.sql("""
                SELECT a.full_name, r.result, r.place, r.distinction
                FROM competition_results r JOIN accounts a ON a.id = r.account_id
                JOIN competitions c ON c.id = r.competition_id
                JOIN organization_access s ON s.organization_id = c.organization_id
                WHERE s.account_id = :staff AND c.id = :event ORDER BY r.place, a.full_name, a.id
                """).param("staff", staff).param("event", event).query(Participant.class).list();
    }

    boolean hasResults(long account) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM competition_results WHERE account_id = :account)")
            .param("account", account).query(Boolean.class).single();
    }

    List<SportResult> results(long account) {
        return jdbc.sql("""
                SELECT c.sport, c.name, c.venue, c.held_on, r.result, r.place, r.distinction
                FROM competition_results r JOIN competitions c ON c.id = r.competition_id
                WHERE r.account_id = :account ORDER BY r.place, c.held_on DESC, c.id DESC
                """).param("account", account).query(SportResult.class).list();
    }

    record Organization(long id, String name) {}
    record Membership(long organizationId, String organization, long accountId, String fullName, String email) {}
    record Submission(long account, String result, int place, String distinction) {}
    record Event(long id, String sport, String name, String venue, LocalDate heldOn, String organization) {}
    record Participant(String fullName, String result, int place, String distinction) {}
    record SportResult(String sport, String name, String venue, LocalDate heldOn, String result, int place,
                       String distinction) {}
}
