package pt.ua.tqs.mober.fleet;

import java.time.Instant;
import java.util.UUID;
import jakarta.persistence.*;

/** Histórico imutável da identidade e prazo de cada comando; o resultado é registado uma vez. */
@Entity
@Table(name = "pickup_command")
class PickupCommand {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "attempt_id", nullable = false, updatable = false) private PickupAttempt attempt;
    @Column(nullable = false, unique = true, updatable = false, length = 36) private String commandId;
    @Column(nullable = false, updatable = false) private Instant expiresAt;
    @Column(length = 20) private String outcome;
    @Column(length = 200) private String reason;

    protected PickupCommand() { }
    PickupCommand(PickupAttempt attempt, UUID commandId, Instant expiresAt) {
        this.attempt = attempt; this.commandId = commandId.toString(); this.expiresAt = expiresAt;
    }
    void record(MqttUnlockAdapter.Result result) {
        if (outcome != null) return;
        outcome = result.status().name();
        String text = result.reason();
        reason = text == null ? null : text.substring(0, Math.min(200, text.length()));
    }
}
