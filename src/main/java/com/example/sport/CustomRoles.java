package com.example.sport;

import java.sql.Types;
import java.util.List;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
class CustomRoles {
    private static final String ROLES = """
        SELECT r.id, r.name, f.name AS facility, o.name AS organization, r.can_observe
        FROM custom_roles r LEFT JOIN facilities f ON f.id = r.facility_id
        LEFT JOIN sport_organizations o ON o.id = r.organization_id
        """;
    private final JdbcClient jdbc;

    CustomRoles(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<Role> all() {
        return jdbc.sql(ROLES + " ORDER BY r.name, r.id").query(Role.class).list();
    }

    List<Role> assigned(long account) {
        return jdbc.sql(ROLES + """
             JOIN custom_role_members m ON m.role_id = r.id
             WHERE m.account_id = :account ORDER BY r.name, r.id
            """).param("account", account).query(Role.class).list();
    }

    boolean create(String name, Long facility, Long organization, boolean observer) {
        try {
            return jdbc.sql("""
                    INSERT INTO custom_roles (name, facility_id, organization_id, can_observe)
                    SELECT :name, :facility, :organization, :observer
                    WHERE (:facility IS NULL OR EXISTS (SELECT 1 FROM facilities WHERE id = :facility))
                      AND (:organization IS NULL OR EXISTS (SELECT 1 FROM sport_organizations WHERE id = :organization))
                    """).param("name", name).param("facility", facility, Types.BIGINT)
                .param("organization", organization, Types.BIGINT).param("observer", observer).update() == 1;
        } catch (DuplicateKeyException exception) {
            return false;
        }
    }

    boolean assign(long account, long role) {
        try {
            return jdbc.sql("""
                    INSERT INTO custom_role_members (role_id, account_id)
                    SELECT id, :account FROM custom_roles WHERE id = :role
                    """).param("account", account).param("role", role).update() == 1;
        } catch (DuplicateKeyException exception) {
            return true;
        }
    }

    boolean revoke(long account, long role) {
        return jdbc.sql("DELETE FROM custom_role_members WHERE account_id = :account AND role_id = :role")
            .param("account", account).param("role", role).update() == 1;
    }

    record Role(long id, String name, String facility, String organization, boolean canObserve) {}
}
