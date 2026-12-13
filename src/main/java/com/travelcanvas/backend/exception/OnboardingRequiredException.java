package com.travelcanvas.backend.exception;

import org.springframework.security.access.AccessDeniedException;

public final class OnboardingRequiredException extends AccessDeniedException {

    public OnboardingRequiredException() {
        super("Nickname confirmation required");
    }
}
