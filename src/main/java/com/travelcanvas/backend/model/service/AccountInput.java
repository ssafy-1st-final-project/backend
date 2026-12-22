package com.travelcanvas.backend.model.service;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;

final class AccountInput {

    private static final Pattern LOGIN_ID = Pattern.compile("[A-Za-z0-9_]{4,20}");
    private static final int BCRYPT_MAX_BYTES = 72;

    private AccountInput() {
    }

    static String canonicalLoginId(String loginId) {
        if (loginId == null || !LOGIN_ID.matcher(loginId).matches()) {
            return null;
        }
        return loginId.toLowerCase(Locale.ROOT);
    }

    static boolean validRegistrationPassword(String password) {
        return canComparePassword(password) && password.codePointCount(0, password.length()) >= 12;
    }

    /** BCrypt 비교 전에 UTF-8로 인코딩할 수 있는지와 72바이트 상한을 확인한다. */
    static boolean canComparePassword(String password) {
        return password != null && password.length() <= BCRYPT_MAX_BYTES
                && StandardCharsets.UTF_8.newEncoder().canEncode(password)
                && password.getBytes(StandardCharsets.UTF_8).length <= BCRYPT_MAX_BYTES;
    }

    static String validNickname(String nickname) {
        if (nickname == null) {
            return null;
        }
        String stripped = nickname.strip();
        return stripped.isEmpty() || stripped.codePointCount(0, stripped.length()) > 20 ? null : stripped;
    }
}
