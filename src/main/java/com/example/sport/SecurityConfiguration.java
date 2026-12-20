package com.example.sport;

import java.util.Locale;
import java.util.List;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.security.Principal;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.server.ResponseStatusException;

@Configuration
class SecurityConfiguration {
    @Bean
    SecurityFilterChain security(HttpSecurity http, AccountRepository accounts) throws Exception {
        return http
            .authorizeHttpRequests(requests -> requests
                    .requestMatchers("/login", "/register", "/preview", "/demo", "/style.css", "/preview.css", "/error", "/favicon.ico").permitAll()
                .requestMatchers("/facility-map.js", "/preview.js", "/theme.js").permitAll()
                .requestMatchers("/telegram/login", "/telegram/login/**", "/telegram-login.js").permitAll()
                .requestMatchers("/admin/**").hasRole("ADMIN")
                .anyRequest().authenticated())
            .formLogin(login -> login.loginPage("/login").usernameParameter("email"))
            .logout(logout -> logout.logoutSuccessUrl("/login?logout"))
            .addFilterBefore(new AccountSessionFilter(accounts), AuthorizationFilter.class)
            .build();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    UserDetailsService userDetailsService(AccountRepository accounts) {
        return email -> accounts.findByEmail(normalizeEmail(email))
            .map(SignedInAccount::new)
            .orElseThrow(() -> new UsernameNotFoundException("Аккаунт не найден"));
    }

    static String normalizeEmail(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }

    static Account currentAccount(AccountRepository accounts, Principal principal) {
        var account = principal instanceof Authentication auth && auth.getPrincipal() instanceof SignedInAccount user
            ? accounts.findById(user.accountId).filter(current -> current.version() == user.version)
            : accounts.findByEmail(principal.getName());
        return account.orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    }

    static final class SignedInAccount extends User {
        private final long accountId;
        private final long version;

        SignedInAccount(Account account) {
            super(account.email(), account.passwordHash(), List.of(new SimpleGrantedAuthority("ROLE_" + account.role())));
            accountId = account.id();
            version = account.version();
        }
    }

    private static final class AccountSessionFilter extends OncePerRequestFilter {
        private final AccountRepository accounts;

        AccountSessionFilter(AccountRepository accounts) {
            this.accounts = accounts;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws IOException, ServletException {
            var authentication = SecurityContextHolder.getContext().getAuthentication();
            if (authentication != null && authentication.getPrincipal() instanceof SignedInAccount user) {
                boolean current = accounts.findById(user.accountId)
                    .filter(account -> account.version() == user.version && account.email().equals(user.getUsername()))
                    .isPresent();
                if (!current) {
                    new SecurityContextLogoutHandler().logout(request, response, authentication);
                    response.sendRedirect(request.getContextPath() + "/login");
                    return;
                }
            }
            chain.doFilter(request, response);
        }
    }
}
