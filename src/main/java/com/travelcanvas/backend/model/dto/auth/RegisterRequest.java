package com.travelcanvas.backend.model.dto.auth;

public record RegisterRequest(String loginId, String password, String nickname) {

    @Override
    public String toString() {
        return "RegisterRequest";
    }
}
