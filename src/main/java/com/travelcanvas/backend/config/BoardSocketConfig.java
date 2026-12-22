package com.travelcanvas.backend.config;

import java.util.regex.Pattern;

import com.travelcanvas.backend.model.service.AuthService;
import com.travelcanvas.backend.model.service.AuthService.AccountAccess;
import com.travelcanvas.backend.model.service.board.BoardService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.config.annotation.web.socket.EnableWebSocketSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.messaging.access.intercept.MessageMatcherDelegatingAuthorizationManager;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableWebSocketMessageBroker
@EnableWebSocketSecurity
@RequiredArgsConstructor
class BoardSocketConfig implements WebSocketMessageBrokerConfigurer {

    static final String BOARD_TOPIC_PREFIX = "/topic/boards";
    static final String BOARD_LIST_TOPIC_PREFIX = "/topic/users";
    static final String BOARD_LIST_TOPIC_SUFFIX = "/boards";
    private static final String BOARD_TOPIC = BOARD_TOPIC_PREFIX + "/{boardId}";
    private static final String BOARD_LIST_TOPIC = BOARD_LIST_TOPIC_PREFIX + "/{userId}" + BOARD_LIST_TOPIC_SUFFIX;
    private static final Pattern BOARD_ID = Pattern.compile("[1-9][0-9]{0,18}");

    private final AccountSocketConfig accountSockets;
    private final AuthService auth;
    private final BoardService boards;

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/ws").addInterceptors(accountSockets);
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.setApplicationDestinationPrefixes("/app");
        registry.enableSimpleBroker(BOARD_TOPIC_PREFIX, BOARD_LIST_TOPIC_PREFIX);
    }

    /** 로그인 세션으로 연결하고 해당 보드 멤버에게만 구독을 허용한다. */
    @Bean
    AuthorizationManager<Message<?>> boardSocketAuthorization() {
        return MessageMatcherDelegatingAuthorizationManager.builder()
                .simpTypeMatchers(SimpMessageType.DISCONNECT, SimpMessageType.UNSUBSCRIBE, SimpMessageType.HEARTBEAT)
                .permitAll()
                .simpTypeMatchers(SimpMessageType.CONNECT)
                .access((sender, message) -> new AuthorizationDecision(canConnect(sender.get())))
                .simpSubscribeDestMatchers(BOARD_LIST_TOPIC)
                .access((sender, message) -> new AuthorizationDecision(
                        canSubscribeToBoardList(sender.get(), message.getVariables().get("userId"))))
                .simpSubscribeDestMatchers(BOARD_TOPIC)
                .access((sender, message) -> new AuthorizationDecision(
                        canSubscribe(sender.get(), message.getVariables().get("boardId"))))
                // 커서 컨트롤러가 발신자의 활성 멤버십을 확인한다. 토픽 직접 발행은 차단한다.
                .simpSubscribeDestMatchers("/app/**").denyAll()
                .simpDestMatchers("/app/boards/{boardId}/cursor").authenticated()
                .anyMessage().denyAll()
                .build();
    }

    private boolean canSubscribeToBoardList(Authentication authentication, String userId) {
        var account = principal(authentication);
        return account != null && Long.toString(account.userId()).equals(userId)
                && auth.checkAccountAccess(account.userId()) == AccountAccess.ALLOWED;
    }

    private boolean canConnect(Authentication authentication) {
        var account = principal(authentication);
        return account != null && auth.checkAccountAccess(account.userId()) == AccountAccess.ALLOWED;
    }

    private boolean canSubscribe(Authentication authentication, String boardId) {
        var account = principal(authentication);
        if (account == null || boardId == null || !BOARD_ID.matcher(boardId).matches()) {
            return false;
        }
        long id;
        try {
            id = Long.parseLong(boardId);
        } catch (NumberFormatException outOfRange) {
            return false;
        }
        // 보드 멤버 조회에서 활성 여부와 온보딩 상태도 함께 확인한다.
        return boards.isMember(id, account.userId());
    }

    private static AccountPrincipal principal(Authentication authentication) {
        if (authentication != null && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof AccountPrincipal account) {
            return account;
        }
        return null;
    }
}
