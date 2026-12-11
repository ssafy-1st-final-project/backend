package com.travelcanvas.backend.model.dto.auth;

public record CsrfResponse(String headerName, String token) {
}
