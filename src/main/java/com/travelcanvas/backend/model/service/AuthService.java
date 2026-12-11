package com.travelcanvas.backend.model.service;

import com.travelcanvas.backend.exception.AuthException;
import com.travelcanvas.backend.exception.AuthException.Reason;
import com.travelcanvas.backend.model.dao.UserAccountMapper;
import com.travelcanvas.backend.model.dto.auth.RegisterRequest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class AuthService {

    private final UserAccountMapper accounts;
    private final BCryptPasswordEncoder passwordEncoder;

    AuthService(UserAccountMapper accounts, BCryptPasswordEncoder passwordEncoder) {
        this.accounts = accounts;
        this.passwordEncoder = passwordEncoder;
    }

    public void register(RegisterRequest request) {
        String loginId = AccountInput.canonicalLoginId(request.loginId());
        if (loginId == null) {
            throw new AuthException(Reason.INVALID_LOGIN_ID);
        }

        String password = request.password();
        if (!AccountInput.canComparePassword(password) || password.codePointCount(0, password.length()) < 12) {
            throw new AuthException(Reason.INVALID_PASSWORD);
        }

        String nickname = request.nickname() == null ? "" : request.nickname().strip();
        if (nickname.isEmpty() || nickname.codePointCount(0, nickname.length()) > 20) {
            throw new AuthException(Reason.INVALID_NICKNAME);
        }

        try {
            accounts.insertLocalAccount(loginId, passwordEncoder.encode(password), nickname);
        } catch (DuplicateKeyException ex) {
            throw new AuthException(Reason.LOGIN_ID_TAKEN);
        }
    }
}
