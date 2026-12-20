package org.pct.uss.service.impl;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.pct.uss.domain.model.Appointment;
import org.pct.uss.repository.IdempotencyKeyRepository;
import org.pct.uss.service.IdempotencyService;
import org.pct.uss.service.dto.BookingCommand;
import org.pct.uss.service.dto.BookingResult;
import org.pct.uss.service.dto.IdempotencyLookup;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class IdempotencyServiceImpl implements IdempotencyService {

    private static final String HASH_ALGORITHM = "SHA-256";

    private final IdempotencyKeyRepository idempotencyKeyRepository;

    @Override
    public String hash(BookingCommand request) {
        String canonical = "v1|"
                + request.vehicleId() + "|"
                + request.serviceTypeId() + "|"
                + request.dealershipId() + "|"
                + request.startTime().toInstant();
        return sha256Hex(canonical);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<IdempotencyLookup> find(String idempotencyKey) {
        return idempotencyKeyRepository.findById(idempotencyKey)
                .map(key -> new IdempotencyLookup(
                        key.getRequestHash(),
                        BookingResult.from(key.getAppointment())));
    }

    @Override
    @Transactional
    public void reserve(String idempotencyKey, String requestHash) {
        // IdempotencyKey has a client-assigned PK, so JpaRepository.save() would treat
        // the new entity as detached and use merge(). A native INSERT is required to
        // surface the primary-key conflict for concurrent same-key requests.
        idempotencyKeyRepository.insertReservation(idempotencyKey, requestHash);
    }

    @Override
    @Transactional
    public void attach(String idempotencyKey, Appointment appointment) {
        idempotencyKeyRepository.attachAppointment(idempotencyKey, appointment.getId());
    }

    private String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance(HASH_ALGORITHM);
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available", exception);
        }
    }
}
