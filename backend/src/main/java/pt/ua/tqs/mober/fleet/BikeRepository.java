package pt.ua.tqs.mober.fleet;

import java.util.List;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BikeRepository extends JpaRepository<Bike, Long> {
	@Override
	@EntityGraph(attributePaths = "hubAtual")
	List<Bike> findAll();
}
