package com.example.sport;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

interface AccountRepository extends JpaRepository<Account, Long> {
    Optional<Account> findByTelegramId(long telegramId);
    Optional<Account> findByEmail(String email);
    java.util.List<Account> findTop2ByFullNameIgnoreCase(String fullName);

    default Optional<Account> resolveParticipant(String value) {
        String name = value.strip();
        int marker = name.lastIndexOf(" №");
        if (marker > 0) {
            try {
                return findById(Long.parseLong(name.substring(marker + 2)))
                    .filter(person -> person.fullName().equalsIgnoreCase(name.substring(0, marker)));
            } catch (NumberFormatException ignored) {
                return Optional.empty();
            }
        }
        var matches = findTop2ByFullNameIgnoreCase(name);
        return matches.size() == 1 ? Optional.of(matches.get(0)) : Optional.empty();
    }

    boolean existsByRole(String role);
}
