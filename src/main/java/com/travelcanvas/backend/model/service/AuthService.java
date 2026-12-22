package com.travelcanvas.backend.model.service;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.travelcanvas.backend.exception.AuthException;
import com.travelcanvas.backend.exception.AuthException.Reason;
import com.travelcanvas.backend.model.dao.UserAccountMapper;
import com.travelcanvas.backend.model.dto.auth.MeResponse;
import com.travelcanvas.backend.model.dto.auth.RegisterRequest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {

    private final UserAccountMapper accounts;
    private final BCryptPasswordEncoder passwordEncoder;
    private final ApplicationEventPublisher events;
    private final String dummyPasswordHash;

    AuthService(UserAccountMapper accounts, BCryptPasswordEncoder passwordEncoder, ApplicationEventPublisher events) {
        this.accounts = accounts;
        this.passwordEncoder = passwordEncoder;
        this.events = events;
        this.dummyPasswordHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    /** 가입 입력을 검증하고 비밀번호를 해시해 일반 계정을 생성한다. */
    public void register(RegisterRequest request) {
        String loginId = AccountInput.canonicalLoginId(request.loginId());
        if (loginId == null) {
            throw new AuthException(Reason.INVALID_LOGIN_ID);
        }

        String password = request.password();
        if (!AccountInput.canComparePassword(password) || password.codePointCount(0, password.length()) < 12) {
            throw new AuthException(Reason.INVALID_PASSWORD);
        }

        String nickname = requireNickname(request.nickname());

        try {
            accounts.insertLocalAccount(loginId, passwordEncoder.encode(password), nickname);
        } catch (DuplicateKeyException ex) {
            // 동시 가입의 중복 여부는 DB의 고유 제약으로 확정한다.
            throw new AuthException(Reason.LOGIN_ID_TAKEN);
        }
    }

    /** 일반 계정의 비밀번호를 검증하고 활성 계정이면 로그인 시각을 기록한다. */
    public Optional<LocalLogin> loginWithPassword(String loginId, String password) {
        if (!AccountInput.canComparePassword(password)) {
            return Optional.empty();
        }

        String canonicalLoginId = AccountInput.canonicalLoginId(loginId);
        var account = canonicalLoginId == null ? null : accounts.findActiveLocalCredentials(canonicalLoginId);
        // 계정을 찾지 못해도 BCrypt 비교를 거쳐 계정 유무에 따른 응답 시간 차이를 줄인다.
        String hash = account == null ? dummyPasswordHash : account.passwordHash();
        if (!passwordEncoder.matches(password, hash) || account == null
                || accounts.recordLogin(account.userId()) == 0) {
            return Optional.empty();
        }
        return Optional.of(new LocalLogin(account.userId(), canonicalLoginId));
    }

    /** 카카오 계정 조회·생성과 로그인 기록을 한 트랜잭션에서 처리한다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public long loginWithKakao(String providerUserId, String suggestedNickname) {
        Long userId = accounts.findKakaoUserId(providerUserId);
        if (userId == null) {
            try {
                accounts.insertKakaoAccount(providerUserId,
                        Objects.requireNonNullElse(AccountInput.validNickname(suggestedNickname), ""));
            } catch (DuplicateKeyException ex) {
                // 첫 로그인이 겹치면 READ_COMMITTED에서 먼저 커밋된 계정을 다시 읽는다.
            }
            userId = accounts.findKakaoUserId(providerUserId);
        }
        // 로그인 기록을 갱신할 때도 활성 계정인지 확인해 조회 뒤 탈퇴한 계정을 거부한다.
        if (userId == null || accounts.recordLogin(userId) == 0) {
            throw new AuthException(Reason.UNAUTHENTICATED);
        }
        return userId;
    }

    /** 현재 계정 상태에 따라 보호 기능의 사용 가능 여부를 판단한다. */
    public AccountAccess checkAccountAccess(long userId) {
        Boolean onboarded = accounts.findActiveOnboardingStatus(userId);
        if (onboarded == null) {
            return AccountAccess.ACCOUNT_UNAVAILABLE;
        }
        return onboarded ? AccountAccess.ALLOWED : AccountAccess.ONBOARDING_REQUIRED;
    }

    public MeResponse getProfile(long userId) {
        var account = accounts.findActiveAccount(userId);
        if (account == null) {
            throw new AuthException(Reason.UNAUTHENTICATED);
        }
        return MeResponse.builder()
                .userId(account.userId())
                .provider(account.provider())
                .loginId(account.loginId())
                .nickname(account.nickname())
                .createdAt(account.createdAt())
                .onboarded(account.onboarded())
                .developer(account.developer())
                .build();
    }

    /** 첫 닉네임 저장과 온보딩 완료 상태 전이를 한 트랜잭션에서 처리한다. */
    @Transactional
    public MeResponse completeKakaoOnboarding(long userId, String nickname) {
        accounts.finishKakaoOnboarding(userId, requireNickname(nickname));
        var profile = getProfile(userId);
        if (!"KAKAO".equals(profile.provider())) {
            throw new AuthException(Reason.ONBOARDING_FORBIDDEN);
        }
        return profile;
    }

    /** 다른 세션에서도 새 닉네임을 읽을 수 있도록 계정에 저장한다. */
    @Transactional
    public MeResponse updateNickname(long userId, String nickname) {
        accounts.updateNickname(userId, requireNickname(nickname));
        return getProfile(userId);
    }

    /** 식별자는 재가입 방지를 위해 보존하고, 탈퇴가 커밋되면 세션 종료와 카카오 연결 해제를 진행한다. */
    @Transactional
    public void withdraw(long userId, String currentPassword) {
        var account = accounts.findWithdrawalAccount(userId);
        if (account == null) {
            throw new AuthException(Reason.UNAUTHENTICATED);
        }
        if ("LOCAL".equals(account.provider()) && (!AccountInput.canComparePassword(currentPassword)
                || !passwordEncoder.matches(currentPassword, account.passwordHash()))) {
            throw new AuthException(Reason.INVALID_CURRENT_PASSWORD);
        }
        // 동시에 탈퇴를 요청해도 상태를 바꾼 트랜잭션만 후속 처리를 실행한다.
        if (accounts.deactivate(userId) != 1) {
            throw new AuthException(Reason.UNAUTHENTICATED);
        }
        events.publishEvent(new AccountWithdrawn(userId, account.providerUserId()));
    }

    public record AccountWithdrawn(long userId, String kakaoUserId) {
        @Override
        public String toString() {
            return "AccountWithdrawn";
        }
    }

    private String requireNickname(String input) {
        String nickname = AccountInput.validNickname(input);
        if (nickname == null) {
            throw new AuthException(Reason.INVALID_NICKNAME);
        }
        return nickname;
    }

    public record LocalLogin(long userId, String loginId) {
    }

    public enum AccountAccess {
        ALLOWED,
        ONBOARDING_REQUIRED,
        ACCOUNT_UNAVAILABLE
    }
}
