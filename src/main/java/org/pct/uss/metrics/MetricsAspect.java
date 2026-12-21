package org.pct.uss.metrics;

import lombok.RequiredArgsConstructor;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.pct.uss.exception.AppointmentConflictException;
import org.pct.uss.exception.IdempotencyConflictException;
import org.pct.uss.exception.RequestValidationException;
import org.pct.uss.exception.ResourceNotFoundException;
import org.pct.uss.service.dto.AvailabilityResult;
import org.springframework.stereotype.Component;

/**
 * Cross-cutting metrics advice. Service and handler logic stay focused on behavior; this
 * aspect owns timing, outcome mapping, and Micrometer calls.
 */
@Aspect
@Component
@RequiredArgsConstructor
public class MetricsAspect {

    private final AppointmentMetrics appointmentMetrics;

    @Around("@annotation(org.pct.uss.metrics.TrackBooking)")
    public Object aroundBooking(ProceedingJoinPoint joinPoint) throws Throwable {
        long startedAt = System.nanoTime();
        String outcome = "success";
        try {
            return joinPoint.proceed();
        } catch (AppointmentConflictException | IdempotencyConflictException exception) {
            outcome = "conflict";
            throw exception;
        } catch (RequestValidationException exception) {
            outcome = "validation_error";
            throw exception;
        } catch (ResourceNotFoundException exception) {
            outcome = "not_found";
            throw exception;
        } catch (Throwable throwable) {
            outcome = "error";
            throw throwable;
        } finally {
            appointmentMetrics.recordBooking(outcome, System.nanoTime() - startedAt);
        }
    }

    @Around("@annotation(org.pct.uss.metrics.TrackAvailability)")
    public Object aroundAvailability(ProceedingJoinPoint joinPoint) throws Throwable {
        long startedAt = System.nanoTime();
        Object result = joinPoint.proceed();
        if (result instanceof AvailabilityResult availabilityResult) {
            appointmentMetrics.recordAvailability(
                    availabilityResult.available(), System.nanoTime() - startedAt);
        }
        return result;
    }

    @Around("@annotation(org.pct.uss.metrics.TrackIdempotentReplay)")
    public Object aroundIdempotentReplay(ProceedingJoinPoint joinPoint) throws Throwable {
        Object result = joinPoint.proceed();
        appointmentMetrics.recordIdempotentReplay();
        return result;
    }
}
