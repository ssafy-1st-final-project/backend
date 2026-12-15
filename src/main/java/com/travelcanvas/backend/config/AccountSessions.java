package com.travelcanvas.backend.config;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.travelcanvas.backend.model.service.AuthService;
import com.travelcanvas.backend.model.service.AuthService.AccountWithdrawn;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.HttpSessionBindingEvent;
import jakarta.servlet.http.HttpSessionBindingListener;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
@RequiredArgsConstructor
class AccountSessions {

    private static final String KEY = AccountSessions.class.getName();
    private final AuthService authService;
    private final Map<Long, Set<Binding>> active = new ConcurrentHashMap<>();

    /** 로그인 성공 뒤 교체된 세션을 등록하고, 인증 도중 탈퇴가 커밋된 경우 즉시 종료한다. */
    boolean register(HttpServletRequest request, Authentication authentication) {
        var account = (AccountPrincipal) authentication.getPrincipal();
        var binding = new Binding(account.userId(), request.getSession());
        binding.session.setAttribute(KEY, binding);
        if (authService.checkAccountAccess(account.userId()) == AuthService.AccountAccess.ACCOUNT_UNAVAILABLE) {
            binding.invalidate();
            return false;
        }
        return true;
    }

    @Order(0)
    @TransactionalEventListener
    void terminate(AccountWithdrawn event) {
        // invalidate가 valueUnbound를 호출하므로 해당 계정의 목록을 먼저 분리한다.
        var bindings = active.remove(event.userId());
        if (bindings != null) {
            bindings.forEach(Binding::invalidate);
        }
    }

    // 세션 ID가 변경되거나 같은 브라우저에서 계정을 전환해도 이전 등록을 남기지 않는다.
    @RequiredArgsConstructor
    private final class Binding implements HttpSessionBindingListener {
        private final long userId;
        private final HttpSession session;
        private final SessionSockets sockets = new SessionSockets();

        @Override
        public void valueBound(HttpSessionBindingEvent event) {
            active.compute(userId, (id, current) -> {
                Set<Binding> bindings = current == null ? new HashSet<>() : current;
                bindings.add(this);
                return bindings;
            });
        }

        @Override
        public void valueUnbound(HttpSessionBindingEvent event) {
            active.computeIfPresent(userId, (id, bindings) -> {
                bindings.remove(this);
                return bindings.isEmpty() ? null : bindings;
            });
            sockets.closeAll();
        }

        void invalidate() {
            try {
                if (session.getAttribute(KEY) == this) {
                    session.invalidate();
                }
            } catch (IllegalStateException alreadyExpired) {
                // 다른 요청에서 로그아웃했으면 valueUnbound가 정리한다.
            }
        }
    }

    static SessionSockets sockets(HttpSession session) {
        return session != null && session.getAttribute(KEY) instanceof Binding binding ? binding.sockets : null;
    }
}
