package pt.ua.tqs.mober.fleet;

import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class ReservationExpiration {
    private static final Logger LOG = LoggerFactory.getLogger(ReservationExpiration.class);
    private final ReservationRepository reservations;
    private final ReservationService service;
    private final Clock clock;

    ReservationExpiration(ReservationRepository reservations, ReservationService service, Clock clock) {
        this.reservations = reservations;
        this.service = service;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${mober.reservations.expiration-interval-ms:15000}")
    void expireDue() {
        for (Long id : reservations.findDueIds(clock.instant())) {
            try {
                service.expire(id);
            } catch (RuntimeException ex) {
                LOG.error("Não foi possível expirar a reserva {}. Será repetido.", id, ex);
            }
        }
    }
}
