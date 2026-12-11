package com.travelcanvas.backend.model.service;

import java.io.Serializable;
import java.security.Principal;
import java.util.List;
import java.util.UUID;

import com.travelcanvas.backend.model.dao.UserAccountMapper;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

@Component
final class LocalAuthenticationProvider implements AuthenticationProvider {

    private final UserAccountMapper accounts;
    private final BCryptPasswordEncoder passwordEncoder;
    private final String dummyHash;

    LocalAuthenticationProvider(UserAccountMapper accounts, BCryptPasswordEncoder passwordEncoder) {
        this.accounts = accounts;
        this.passwordEncoder = passwordEncoder;
        this.dummyHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    @Override
    public Authentication authenticate(Authentication authentication) {
        String password = (String) authentication.getCredentials();
        if (!AccountInput.canComparePassword(password)) {
            throw new BadCredentialsException("Invalid credentials");
        }

        String loginId = AccountInput.canonicalLoginId(authentication.getName());
        var account = loginId == null ? null : accounts.findActiveLocalCredentials(loginId);
        // Keep failed lookups on the BCrypt path, too.
        String hash = account == null ? dummyHash : account.passwordHash();
        if (!passwordEncoder.matches(password, hash) || account == null || accounts.recordLogin(account.userId()) == 0) {
            throw new BadCredentialsException("Invalid credentials");
        }

        return UsernamePasswordAuthenticationToken.authenticated(
                new LocalPrincipal(account.userId(), loginId), null, List.of());
    }

    @Override
    public boolean supports(Class<?> authenticationType) {
        return UsernamePasswordAuthenticationToken.class.isAssignableFrom(authenticationType);
    }

    record LocalPrincipal(long userId, String loginId) implements Principal, Serializable {

        @Override
        public String getName() {
            return loginId;
        }
    }
}
