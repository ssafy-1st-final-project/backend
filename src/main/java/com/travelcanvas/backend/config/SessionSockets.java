package com.travelcanvas.backend.config;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import lombok.extern.slf4j.Slf4j;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;

/** 로그인 세션 하나에서 열린 탭들의 연결만 관리한다. */
@Slf4j
final class SessionSockets {
    private final Set<WebSocketSession> sockets = ConcurrentHashMap.newKeySet();
    private volatile boolean closed;

    boolean add(WebSocketSession socket) {
        sockets.add(socket);
        // 핸드셰이크 도중 로그아웃했으면 늦게 도착한 연결도 거부한다.
        if (closed) {
            sockets.remove(socket);
            return false;
        }
        return true;
    }

    void remove(WebSocketSession socket) {
        sockets.remove(socket);
    }

    void closeAll() {
        closed = true;
        for (var socket : sockets) {
            try {
                socket.close(CloseStatus.POLICY_VIOLATION);
            } catch (IOException | IllegalStateException ex) {
                log.warn("세션이 끝난 WebSocket 연결을 닫지 못했습니다.");
            }
        }
        sockets.clear();
    }
}
