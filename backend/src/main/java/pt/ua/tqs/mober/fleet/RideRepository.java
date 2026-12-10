package pt.ua.tqs.mober.fleet;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

interface RideRepository extends JpaRepository<Ride, Long> {

	/** A viagem aberta do estafeta, se tiver alguma. */
	Optional<Ride> findByActiveUserId(Long userId);
}
