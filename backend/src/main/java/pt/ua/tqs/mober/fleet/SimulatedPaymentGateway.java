package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Service;

import pt.ua.tqs.mober.user.User;

/**
 * Gateway de pagamento simulada para cobrança de taxas de reserva, viagens e reembolsos.
 * Inclui ganchos de simulação de falhas para testes unitários, de integração e BDD.
 */
@Service
public class SimulatedPaymentGateway {

    public record Result(boolean succeeded, String failureReason) { }

    private volatile boolean failCharges;
    private final Set<String> failNextChargeEmails = ConcurrentHashMap.newKeySet();

    public void setFailCharges(boolean failCharges) {
        this.failCharges = failCharges;
    }

    public void failNextChargeForUser(String email) {
        if (email != null && !email.isBlank()) {
            failNextChargeEmails.add(email.strip().toLowerCase(Locale.ROOT));
        }
    }

    public void reset() {
        this.failCharges = false;
        this.failNextChargeEmails.clear();
    }

    public Result charge(User user, BigDecimal amount, String description) {
        if (amount == null || amount.signum() < 0) {
            throw new IllegalArgumentException("O valor da cobrança não pode ser negativo.");
        }
        String email = user != null && user.getEmail() != null ? user.getEmail().strip().toLowerCase(Locale.ROOT) : null;
        if (failCharges || (email != null && failNextChargeEmails.remove(email))) {
            return new Result(false, "Pagamento recusado pelo fornecedor simulado.");
        }
        return new Result(true, null);
    }

    public Result refund(User user, BigDecimal amount, String description) {
        if (amount == null || amount.signum() < 0) {
            throw new IllegalArgumentException("O valor do reembolso não pode ser negativo.");
        }
        return new Result(true, null);
    }
}
