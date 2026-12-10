package pt.ua.tqs.mober.bdd;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import com.jayway.jsonpath.JsonPath;
import io.cucumber.java.After;
import io.cucumber.java.pt.Dado;
import io.cucumber.java.pt.Então;
import io.cucumber.java.pt.Quando;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import pt.ua.tqs.mober.fleet.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Verifica o filtro de substitutas pela API, com dados próprios de cada cenário. */
public class ReplacementSearchSteps {
    @Autowired MockMvc mvc;
    @Autowired HubRepository hubs;
    @Autowired BicycleRepository bicycles;
    private final String suffix = UUID.randomUUID().toString();
    private Hub hub;
    private Bicycle first;
    private Bicycle second;
    private List<Map<String, Object>> results;

    @Dado("que existem bicicletas para troca com baterias de {int} e {int} por cento")
    public void eligibleAndIneligible(int low, int eligible) {
        hub = hubs.saveAndFlush(AvailabilityFixtures.hub("Troca " + suffix, BigDecimal.ZERO, BigDecimal.ZERO, 4, true));
        first = bicycles.saveAndFlush(AvailabilityFixtures.bike("low-" + suffix, hub, BicycleStatus.DISPONIVEL, BigDecimal.valueOf(low), false));
        second = bicycles.saveAndFlush(AvailabilityFixtures.bike("eligible-" + suffix, hub, BicycleStatus.DISPONIVEL, BigDecimal.valueOf(eligible), false));
    }

    @Dado("que existem bicicletas para troca num posto inativo e com impedimento por avaria")
    public void blockedAndInactive() {
        hub = hubs.saveAndFlush(AvailabilityFixtures.hub("Troca " + suffix, BigDecimal.ZERO, BigDecimal.ZERO, 4, false));
        first = bicycles.saveAndFlush(AvailabilityFixtures.bike("inactive-" + suffix, hub, BicycleStatus.DISPONIVEL, BigDecimal.valueOf(100), false));
        // Também verificar um posto ativo em que todas as bicicletas estão bloqueadas.
        Hub active = hubs.saveAndFlush(AvailabilityFixtures.hub("Avaria " + suffix, BigDecimal.ONE, BigDecimal.ONE, 4, true));
        second = bicycles.saveAndFlush(AvailabilityFixtures.bike("fault-" + suffix, active, BicycleStatus.DISPONIVEL, BigDecimal.valueOf(100), true));
    }

    @Quando("o estafeta consulta os postos com bicicletas para troca")
    public void search() throws Exception {
        String email = "replacement-" + suffix + "@mober.test";
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Estafeta\",\"email\":\"" + email + "\",\"password\":\"" + UserSteps.PASSWORD + "\"}"))
                .andExpect(status().isCreated());
        String login = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"" + UserSteps.PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String token = JsonPath.read(login, "$.token");
        String json = mvc.perform(get("/api/hubs/availability/replacements")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        results = JsonPath.read(json, "$");
    }

    @Então("a pesquisa de troca apresenta apenas a bicicleta com {int} por cento")
    public void onlyEligible(int battery) {
        Map<String, Object> match = results.stream().filter(item -> hub.getName().equals(item.get("name"))).findFirst().orElseThrow();
        List<?> found = (List<?>) match.get("bikes");
        assertThat(found).hasSize(1);
        assertThat(new BigDecimal(((Map<?, ?>) found.getFirst()).get("battery").toString())).isEqualByComparingTo(BigDecimal.valueOf(battery));
    }

    @Então("a pesquisa de troca não apresenta esses postos")
    public void excludesBlocked() {
        assertThat(results).noneMatch(item -> ("Troca " + suffix).equals(item.get("name")) || ("Avaria " + suffix).equals(item.get("name")));
    }

    @After("@REQ_SCRUM-115")
    public void cleanup() {
        if (first != null) bicycles.deleteById(first.getId());
        if (second != null) {
            Hub secondHub = second.getCurrentHub();
            bicycles.deleteById(second.getId());
            if (secondHub != null && !secondHub.getId().equals(hub.getId())) hubs.deleteById(secondHub.getId());
        }
        if (hub != null) hubs.deleteById(hub.getId());
    }
}
