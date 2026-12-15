package com.travelcanvas.backend.model.dto.auth;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;

@Builder
public record WithdrawRequest(@Schema(format = "password") String currentPassword) {

    @Override
    public String toString() {
        return "WithdrawRequest";
    }

    public static class WithdrawRequestBuilder {
        @Override
        public String toString() {
            return "WithdrawRequestBuilder";
        }
    }
}
