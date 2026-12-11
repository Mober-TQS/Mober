package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;
import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:deposittest;DB_CLOSE_DELAY=-1", "spring.datasource.driver-class-name=org.h2.Driver", "spring.jpa.hibernate.ddl-auto=create-drop"})
@Transactional
class SimulatedDepositServiceTest {
    @Autowired UserRepository users;
    @Autowired SimulatedDepositService service;
    @Autowired DepositAuthorizationRepository deposits;

    @Test
    void retriesDoNotDuplicateAuthorizationAndReleaseIsIdempotent() {
        User user = users.saveAndFlush(new User("Courier", "deposit-test@example.org", "hash", Role.COURIER));
        var first = service.authorize("pickup-1", user, new BigDecimal("10.00"));
        var retry = service.authorize("pickup-1", user, new BigDecimal("10"));
        assertThat(retry.getOperationKey()).isEqualTo(first.getOperationKey());
        assertThat(deposits.count()).isEqualTo(1);
        assertThatThrownBy(() -> service.authorize("pickup-1", user, new BigDecimal("11")))
                .isInstanceOf(IllegalArgumentException.class);
        service.release("pickup-1");
        Instant releasedAt = first.getReleasedAt();
        service.release("pickup-1");
        assertThat(first.getStatus()).isEqualTo(DepositAuthorization.Status.RELEASED);
        assertThat(first.getReleasedAt()).isEqualTo(releasedAt);
        assertThat(service.authorize("pickup-1", user, new BigDecimal("10")).getStatus())
                .isEqualTo(DepositAuthorization.Status.RELEASED);
    }
}
