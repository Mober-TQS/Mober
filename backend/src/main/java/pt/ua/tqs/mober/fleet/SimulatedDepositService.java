package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Clock;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

/** Adaptador interno de operações simuladas. */
@Service
class SimulatedDepositService {
    private final DepositAuthorizationRepository deposits;
    private final Clock clock;
    private final UserRepository users;
    private volatile boolean failAuthorizations;

    SimulatedDepositService(DepositAuthorizationRepository deposits, Clock clock, UserRepository users) {
        this.deposits = deposits;
        this.clock = clock;
        this.users = users;
    }

    public void setFailAuthorizations(boolean failAuthorizations) {
        this.failAuthorizations = failAuthorizations;
    }

    public void reset() {
        this.failAuthorizations = false;
    }

    @Transactional
    DepositAuthorization authorize(String operationKey, User user, BigDecimal amount) {
        if (failAuthorizations) {
            throw new IllegalStateException("Não foi possível autorizar a caução.");
        }
        if (operationKey == null || operationKey.isBlank() || operationKey.length() > 64
                || user == null || user.getId() == null || amount == null || amount.signum() <= 0
                || amount.scale() > 2 || amount.precision() - amount.scale() > 8) {
            throw new IllegalArgumentException("Dados de autorização de caução inválidos.");
        }
        User lockedUser = users.findByIdForUpdate(user.getId())
                .orElseThrow(() -> new IllegalArgumentException("Utilizador inexistente."));
        return deposits.findByOperationKey(operationKey).map(existing -> {
            if (!existing.matches(user.getId(), amount)) {
                throw new IllegalArgumentException("A referência de caução já pertence a outra operação.");
            }
            return existing;
        }).orElseGet(() -> deposits.saveAndFlush(new DepositAuthorization(operationKey, lockedUser, amount, clock.instant())));
    }

    /** Uma caução já autorizada (a da reserva), sem autorizar outra. */
    @Transactional
    DepositAuthorization existing(String operationKey) {
        return deposits.findByOperationKey(operationKey)
                .orElseThrow(() -> new IllegalStateException("Caução inexistente."));
    }

    @Transactional
    void release(String operationKey) {
        DepositAuthorization deposit = deposits.findByOperationKey(operationKey)
                .orElseThrow(() -> new IllegalArgumentException("Caução inexistente."));
        deposit.release(clock.instant());
    }
}
