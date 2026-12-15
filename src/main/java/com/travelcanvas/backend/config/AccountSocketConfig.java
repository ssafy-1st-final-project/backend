package com.travelcanvas.backend.config;

import java.util.Map;

import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;
import org.springframework.web.socket.server.HandshakeInterceptor;

/** STOMP 엔드포인트에 이 인터셉터를 지정하면 HTTP 세션이 끝날 때 해당 연결도 닫힌다. */
@Component
public class AccountSocketConfig implements WebSocketMessageBrokerConfigurer, HandshakeInterceptor {

    private static final String KEY = SessionSockets.class.getName();

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler handler, Map<String, Object> attributes) {
        if (!(request instanceof ServletServerHttpRequest servlet)) {
            return false;
        }
        var sockets = AccountSessions.sockets(servlet.getServletRequest().getSession(false));
        if (sockets == null) {
            return false;
        }
        attributes.put(KEY, sockets);
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler handler, Exception exception) {
        // 실제 연결이 열릴 때 등록한다.
    }

    @Override
    public void configureWebSocketTransport(WebSocketTransportRegistration registration) {
        registration.addDecoratorFactory(handler -> new WebSocketHandlerDecorator(handler) {
            @Override
            public void afterConnectionEstablished(WebSocketSession session) throws Exception {
                if (!(session.getAttributes().get(KEY) instanceof SessionSockets sockets) || !sockets.add(session)) {
                    session.close(CloseStatus.POLICY_VIOLATION);
                    return;
                }
                super.afterConnectionEstablished(session);
            }

            @Override
            public void afterConnectionClosed(WebSocketSession session, CloseStatus status) throws Exception {
                if (session.getAttributes().get(KEY) instanceof SessionSockets sockets) {
                    sockets.remove(session);
                }
                super.afterConnectionClosed(session, status);
            }
        });
    }
}
