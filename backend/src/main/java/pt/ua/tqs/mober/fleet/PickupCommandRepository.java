package pt.ua.tqs.mober.fleet;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

interface PickupCommandRepository extends JpaRepository<PickupCommand, Long> {
    Optional<PickupCommand> findByCommandId(String commandId);
}
