package com.example.sport;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

@Component
class AccountNavigation {
    private final HttpServletRequest request;
    private final AccountRepository accounts;
    private final FacilityVisits visits;
    private final Competitions competitions;
    private final ProfileDirectory directory;

    AccountNavigation(HttpServletRequest request, AccountRepository accounts, FacilityVisits visits,
                      Competitions competitions, ProfileDirectory directory) {
        this.request = request;
        this.accounts = accounts;
        this.visits = visits;
        this.competitions = competitions;
        this.directory = directory;
    }

    public Roles roles() {
        Account account = SecurityConfiguration.currentAccount(accounts, request.getUserPrincipal());
        return new Roles("ADMIN".equals(account.role()),
            !visits.assignedFacilities(account.id()).isEmpty(),
            !competitions.assignedOrganizations(account.id()).isEmpty(),
            competitions.hasResults(account.id()), directory.isObserver(account.id()));
    }

    public record Roles(boolean administrator, boolean staff, boolean organizer,
                        boolean professional, boolean observer) {}
}
