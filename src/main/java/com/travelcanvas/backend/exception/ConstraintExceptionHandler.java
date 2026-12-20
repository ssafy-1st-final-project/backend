package com.travelcanvas.backend.exception;

import com.travelcanvas.backend.controller.ConstraintController;
import com.travelcanvas.backend.controller.ItineraryController;
import com.travelcanvas.backend.exception.ConstraintException.Reason;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice(assignableTypes = {ConstraintController.class, ItineraryController.class})
class ConstraintExceptionHandler {
    @ExceptionHandler(RoutingUnavailableException.class)
    ResponseEntity<ApiError> routingUnavailable(RoutingUnavailableException ex) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(ApiError.builder()
                .code("ERR_ROUTING_UNAVAILABLE").message(ex.getMessage()).build());
    }

    @ExceptionHandler(PlanConflictException.class)
    ResponseEntity<PlanConflictResponse> conflict(PlanConflictException ex) {
        return ResponseEntity.status(422).body(PlanConflictResponse.builder().code("ERR_NO_FEASIBLE_PLAN")
                .message("함께 적용할 수 없는 조건을 수정하거나 꺼 주세요.").constraintIds(ex.constraintIds()).build());
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<ApiError> invalidRequest(HttpServletRequest request) {
        return handle(new ConstraintException(request.getRequestURI().endsWith("/candidate-sets")
                ? Reason.INVALID_CANDIDATE : Reason.VALIDATION));
    }

    @ExceptionHandler(ConstraintException.class)
    ResponseEntity<ApiError> handle(ConstraintException ex) {
        var status = switch (ex.getReason()) {
            case INVALID_CANDIDATE, VALIDATION -> HttpStatus.BAD_REQUEST;
            case BOARD_FORBIDDEN -> HttpStatus.FORBIDDEN;
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case CANDIDATE_SET_STALE, ITINERARY_STALE -> HttpStatus.CONFLICT;
        };
        return ResponseEntity.status(status).body(ApiError.builder()
                .code("ERR_" + ex.getReason()).message(ex.getMessage()).build());
    }
}
