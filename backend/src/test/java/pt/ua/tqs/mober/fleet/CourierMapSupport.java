package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.microsoft.playwright.Page;

import pt.ua.tqs.mober.TestDatabaseConfig;
import pt.ua.tqs.mober.support.web.BrowserSupport;
import pt.ua.tqs.mober.support.web.LoginPage;
import pt.ua.tqs.mober.support.web.MapPage;
import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestDatabaseConfig.class)
abstract class CourierMapSupport extends BrowserSupport {
	@Autowired HubRepository hubs;
	@Autowired BicycleRepository bicycles;
	@Autowired UserRepository users;
	@Autowired PasswordEncoder encoder;
	@Autowired JdbcTemplate jdbc;

	private final String suffix = UUID.randomUUID().toString().substring(0, 8);
	private final List<Hub> stations = new ArrayList<>();
	private final List<Bicycle> bikes = new ArrayList<>();
	private final List<User> couriers = new ArrayList<>();

	@AfterEach
	void removeFixtures() {
		// O CASCADE inclui as tabelas que apontam para a reserva (por exemplo, os pagamentos).
		jdbc.execute("truncate table reservation, deposit_authorization cascade");
		bicycles.deleteAll(bikes);
		hubs.deleteAll(stations);
		users.deleteAll(couriers);
	}

	MapPage openMap() {
		return openMap(page);
	}

	MapPage openMap(Page session) {
		String password = "password-de-teste";
		User courier = users.save(new User("Estafeta", suffix + "-" + couriers.size() + "@mober.test", encoder.encode(password), Role.COURIER));
		couriers.add(courier);
		new LoginPage(session).login(courier.getEmail(), password);
		return new MapPage(session);
	}

	Hub hub(String name, double latitude) {
		return hub(name, latitude, 4);
	}

	Hub hub(String name, double latitude, int capacity) {
		Hub hub = hubs.save(new Hub(name + suffix, name + " " + suffix,
				BigDecimal.valueOf(latitude), new BigDecimal("-8.65"), capacity));
		stations.add(hub);
		return hub;
	}

	String bike(Hub hub, int percent) {
		Bicycle bike = new Bicycle("bike-" + suffix + "-" + bikes.size(), hub);
		bike.setBatteryPercent(BigDecimal.valueOf(percent));
		bikes.add(bicycles.save(bike));
		return bike.getFleetId();
	}
}
