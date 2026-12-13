package com.example.sport;

import java.security.Principal;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class AccessJournal {
    enum Permission {
        FACILITY("ФОК", "facility_staff", "facility_id", "facilities"),
        ORGANIZATION("Организация", "organization_staff", "organization_id", "sport_organizations"),
        OBSERVER("Наблюдатель", "profile_observers", null, null),
        CUSTOM("Настраиваемая роль", "custom_role_members", "role_id", "custom_roles");

        final String label;
        final String table;
        final String key;
        final String targets;

        Permission(String label, String table, String key, String targets) {
            this.label = label;
            this.table = table;
            this.key = key;
            this.targets = targets;
        }

        public String getLabel() { return label; }
    }

    private final JdbcClient jdbc;
    private final AccountRepository accounts;

    AccessJournal(JdbcClient jdbc, AccountRepository accounts) {
        this.jdbc = jdbc;
        this.accounts = accounts;
    }

    @Transactional
    boolean change(Principal principal, long account, Permission permission, Long target, boolean grant) {
        long administrator = SecurityConfiguration.currentAccount(accounts, principal).id();
        jdbc.sql("SELECT id FROM accounts WHERE id = :id FOR UPDATE").param("id", account).query(Long.class).single();
        String targetName = permission.label;
        if (permission.key != null) {
            targetName = jdbc.sql("SELECT name FROM " + permission.targets + " WHERE id = :target")
                .param("target", target).query(String.class).optional().orElse(null);
            if (targetName == null) return false;
        }

        String condition = " WHERE account_id = :account";
        if (permission.key != null) condition += " AND " + permission.key + " = :target";
        var lookup = jdbc.sql("SELECT EXISTS (SELECT 1 FROM " + permission.table + condition + ")").param("account", account);
        boolean alreadyGranted = (permission.key == null ? lookup : lookup.param("target", target)).query(Boolean.class).single();
        if (alreadyGranted == grant) return grant;

        String sql = grant
            ? "INSERT INTO " + permission.table + (permission.key == null ? " (account_id) VALUES (:account)"
                : " (account_id, " + permission.key + ") VALUES (:account, :target)")
            : "DELETE FROM " + permission.table + condition;
        var update = jdbc.sql(sql).param("account", account);
        (permission.key == null ? update : update.param("target", target)).update();
        jdbc.sql("""
                INSERT INTO access_changes (administrator_id, account_id, permission_type, target_name, granted)
                VALUES (:administrator, :account, :permission, :target, :grant)
                """)
            .param("administrator", administrator).param("account", account).param("permission", permission.name())
            .param("target", targetName).param("grant", grant).update();
        return true;
    }

    List<Change> changes(String query, Permission permission, long offset) {
        String pattern = "%" + SecurityConfiguration.normalizeEmail(query)
            .replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
        return jdbc.sql("""
                SELECT c.changed_at, admin.full_name AS administrator, person.full_name AS person, person.email,
                       c.permission_type, c.target_name, c.granted
                FROM access_changes c
                JOIN accounts admin ON admin.id = c.administrator_id
                JOIN accounts person ON person.id = c.account_id
                WHERE (:permission = '' OR c.permission_type = :permission)
                  AND (LOWER(person.full_name) LIKE :pattern ESCAPE '!' OR LOWER(person.email) LIKE :pattern ESCAPE '!')
                ORDER BY c.changed_at DESC, c.id DESC OFFSET :offset ROWS FETCH NEXT 51 ROWS ONLY
                """).param("permission", permission == null ? "" : permission.name()).param("pattern", pattern)
            .param("offset", offset).query(Change.class).list();
    }

    record Change(OffsetDateTime changedAt, String administrator, String person, String email,
                  Permission permissionType, String targetName, boolean granted) {}
}
