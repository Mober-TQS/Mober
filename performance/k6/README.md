# Testes k6 do Möber

Executar na raiz do repositório com k6 2.4.0. Ver [SLOs](../../docs/SLOs_mober.md) e [resultados da SCRUM-368 e da SCRUM-107](RESULTS.md).

## T5 · Carga normal

```bash
# API local em localhost:8080
k6 run performance/k6/slo-load.js

# Staging pela rede da UA ou VPN
STAGING_URL=http://deti-tqs-16.ua.pt:8081
curl -fsS "$STAGING_URL/api/status" &&
  k6 run -e BASE_URL="$STAGING_URL" -e TEST_RESERVATIONS=false performance/k6/slo-load.js
```

Em staging só se admite a carga normal na porta 8081. A porta 8080 da VM é produção. Os scripts recusam outros destinos remotos e não seguem redirecionamentos. Cada execução cria contas persistentes com palavras-passe aleatórias. Guardar o prefixo e o contador para limpeza pela equipa da BD. Evitar `--summary-export` porque o k6 pode incluir credenciais de preparação.

Em 60 s (15 s de subida, 30 s de patamar e 15 s de descida), até 20 utilizadores virtuais (VUs) partilham uma conta, cada um com a sua sessão, e até 5 criam contas por iteração. Ambos os fluxos têm de completar o percurso de autenticação, perfil, recusa de acesso administrativo e consulta do mapa.

- O teste falha perante qualquer resposta inesperada ou verificação inválida. Inclui os códigos 401 e 403 esperados e valida a elegibilidade das bicicletas (≥ 75% na implementação atual).
- O p95 tem de respeitar 1 000 ms no login e no registo, 100 ms em cada verificação de permissões e 450 ms no mapa. Os tempos incluem a rede e excluem a preparação.

## Ensaios locais isolados

```bash
performance/k6/run-local.sh ride
performance/k6/run-local.sh progressive
performance/k6/run-local.sh spike
```

Cada comando cria uma stack descartável com PostgreSQL em memória, simulador MQTT e API em porta dinâmica local. Requer Java 21, Maven Wrapper, OpenSSL, curl, Docker Compose com `!override` e as imagens do Compose já disponíveis. O script compila o backend da branch e encerra a stack no fim.

- **Viagem.** Dois estafetas disputam a mesma bicicleta. Exige um 201 e um 409 pelo motivo correto. Verifica a caução, a idempotência da reserva e da devolução, o levantamento, a rejeição num posto cheio e o histórico de pagamentos. Cada operação tem uma única amostra. Para incluir só a disputa na preparação da carga normal local, usar `-e TEST_RESERVATIONS=true -e TEST_BIKE=<id>` numa base descartável. A reserva fica ativa até expirar.
- **Stress progressivo (T10).** Aplica os limites de T5 separadamente a 25, 50, 100 e 150 VUs, com a mesma proporção de utilizadores. Para no primeiro patamar que falhar.
- **Pico e recuperação (T10).** Sobe até 180 VUs em 20 s, mantém 30 s e desce em 10 s. Há 140 VUs de leitura, 30 de autenticação e 10 de escrita de bateria. Depois, 10 VUs leem o mapa durante 60 s. Exige leituras válidas em seis janelas de 10 s e p95 ≤ 450 ms no conjunto e na última janela. O limite de 2 s na autenticação sob stress é experimental.

Os logs de stress ficam na pasta indicada pelo script, fora do repositório. O pico também gera um CSV comprimido. Para executar o pico sem escritas de frota, usar `k6 run performance/k6/slo-spike-stress.js` numa API local sem definir `ADMIN_EMAIL`, `ADMIN_PASSWORD` ou `TEST_BIKE`.

## Verificações complementares

- `python3 performance/k6/test_scenarios.py` verifica os bloqueios de ambiente e simula respostas inválidas em loopback, sem a stack.
- `python3 performance/k6/telemetry.py` observa uma alteração de bateria no broker do Compose local e procura a leitura no mapa em menos de 5 s. Requer API em localhost:8080, relógios sincronizados e uma bicicleta elegível a carregar. Inclui o arranque do k6 e a autenticação.
