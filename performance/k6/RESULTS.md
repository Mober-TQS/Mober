# Resultados k6 · Möber

## SCRUM-368 · T5 · Carga normal em staging, 17/12/2026 às 13h22 UTC

Execução a partir de Ubuntu 24.04 com k6 2.4.0, pela VPN da UA. O primeiro pedido por nome falhou antes do início da carga. O DNS da UA por TCP confirmou o IP documentado. O teste usou `http://192.168.160.40:8081` com `TEST_RESERVATIONS=false`. A API respondeu com estado ok antes e depois. A execução não mede a latência de DNS nem isola a carga de outros serviços da VM.

| Indicador | Medido | Critério |
| --- | ---: | ---: |
| Login p95 | 142,86 ms | ≤ 1 000 ms |
| Registo p95 | 148,33 ms | ≤ 1 000 ms |
| Perfil próprio p95 | 20,68 ms | ≤ 100 ms |
| Recusa de acesso administrativo p95 | 19,68 ms | ≤ 100 ms |
| Mapa p95 | 24,93 ms | ≤ 450 ms |
| Falhas HTTP inesperadas | 0 / 4 307 | 0 |
| Respostas 5xx | 0 / 4 307 | 0 |
| Verificações aprovadas | 4 307 / 4 307 | 100% |

Todos os limites de T5 passaram. Até 25 VUs durante 60 s, incluindo rampas, 810 fluxos recorrentes e 174 novos, 69,71 pedidos/s e p95 HTTP global de 89,66 ms. Foram criadas 175 contas com prefixo `k6-1797513758352-`, incluindo a conta de preparação. Não houve limpeza automática. Não foram executados pico, reservas, viagens nem alterações à frota em staging.

[Saída do k6 em staging](evidence/staging.txt) · [Como repetir os ensaios](README.md)

## T10 · Stress local em 17/12/2026

Os ensaios usaram k6 2.4.0 em stacks descartáveis com o backend limitado a 768 MB, PostgreSQL em memória e simulador MQTT na mesma máquina. Estes resultados não estimam a capacidade da VM.

### Carga progressiva

Quatro execuções sucessivas na mesma stack, com 80% de VUs recorrentes e 20% a criar contas. Os valores incluem a subida de 15 s seguida de 45 s a 25 VUs e, nos outros ensaios, 5 s de subida e 25 s no alvo.

| VUs | Pedidos | Pedidos/s | Login p95 (ms) | Registo p95 (ms) | Perfil p95 (ms) | Acesso recusado p95 (ms) | Mapa p95 (ms) |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 25 | 5501 | 89,41 | 119,55 | 102,35 | 3,29 | 2,08 | 6,66 |
| 50 | 5897 | 188,80 | 113,40 | 103,28 | 2,34 | 1,45 | 4,05 |
| 100 | 11779 | 376,84 | 152,67 | 146,22 | 1,59 | 1,17 | 3,31 |
| 150 | 17643 | 562,57 | 156,94 | 160,60 | 1,72 | 1,28 | 3,98 |

Os 11 critérios de T5 passaram em cada patamar, com 40 820 verificações e zero falhas HTTP inesperadas. Até 150 VUs não se encontrou o ponto de quebra.

### Pico de 180 VUs e recuperação

Durante o pico, 140 VUs consultaram o mapa e o perfil, 30 autenticaram-se ou registaram-se e 10 atualizaram uma bateria. Passaram os 20 critérios da execução original e as 49 173 verificações. Houve 37 951 pedidos, 819 escritas e zero falhas HTTP. No patamar de 30 s a 180 VUs, o CSV registou 27 100 pedidos (903,33 pedidos/s).

| Métrica | p95 com rampas | p95 no patamar de 180 VUs | Limiar do script |
| --- | ---: | ---: | ---: |
| Mapa | 17,16 ms | 16,36 ms | < 1 000 ms |
| Perfil | 10,16 ms | 9,41 ms | < 1 000 ms |
| Estado da API | 9,03 ms | 7,94 ms | < 1 000 ms |
| Registo e login | 182,82 ms | 178,18 ms | < 2 000 ms (experimental) |
| Atualização de bateria | 13,15 ms | 12,42 ms | ≤ 350 ms |

Na recuperação, as 600 leituras válidas do mapa tiveram p95 global de 6,60 ms. Nas seis janelas sucessivas de 10 s, os p95 foram 6,03, 6,37, 6,23, 6,79, 6,66 e 7,41 ms. O mapa já cumpria os 450 ms durante o pico, pelo que não se observou degradação que permitisse estimar um tempo de recuperação.

O pico não incluiu reservas nem devoluções. Após o ensaio, a revisão tornou obrigatória a validade de todas as verificações de autenticação e das respostas HTTP 200 do mapa, perfil, estado e escrita de bateria.

## D6 · Observabilidade local em 17/12/2026

- **[Grafana sob carga](evidence/grafana.png).** Numa repetição do pico, houve 38 057 pedidos sem falhas HTTP. O k6 mediu 900,87 pedidos/s no patamar de 30 s. O máximo de 664,92 pedidos/s no Prometheus usa janelas móveis de 60 s que incluem as rampas. O pool atingiu 3 de 10 ligações ativas. Nenhum alerta disparou durante a carga.
- **[Alerta ativo](evidence/firing.png) e [recuperação](evidence/recovered.png).** Num ensaio separado, parámos o backend às 13h56m19s UTC. A [regra MoberBackendDown](../../observability/prometheus/alerts.yml) passou a `pending` às 13h56m32s e a `firing` 30 s depois. Após o arranque às 13h57m11s, observámos HTTP 200 às 13h57m23s e a regra inativa às 13h57m27s. As [sondagens](evidence/observations.csv) e o painel temporário demonstram a deteção e resolução da falha. A entrega de notificações ficou fora do ensaio.

## Verificações locais complementares

- Na revisão, a carga normal local passou 4 769 verificações com 25 VUs e zero falhas HTTP. Uma simulação separada com uma resposta inválida em 201 confirmou que o k6 reprova o cenário mesmo com 99,5% de sucesso global.
- A viagem passou 21 verificações, incluindo o histórico após repetir a devolução. A reserva demorou 72,72 ms, a repetição da chave 14,12 ms e a devolução 37,70 ms. A repetição mede a resposta da reserva, sem isolar o processamento do pagamento.
- Uma mudança de bateria MQTT apareceu no mapa ao fim de 177 ms. As amostras individuais não demonstram percentis sob carga nem disponibilidade mensal.

## Histórico local · SCRUM-107

> **Data da execução:** 08/12/2026  
> **Ambiente:** Docker Compose local (`mober-database` PostgreSQL 17 + `mober-backend` Java 21 / Spring Boot 4.1.2 com `mem_limit: 768m`), alimentado com `backend/examples/availability-demo.sql` (4 hubs, 5 bicicletas).  
> **Ferramenta:** `grafana/k6:latest`

---

### 1. Carga Normal vs. SLOs (`performance/k6/slo-load.js` — `T5`)

#### Execução A — Carga realista (20 estafetas com reutilização de JWT + 5 novos registos em paralelo, 1 min)
- **Total de pedidos:** `4 381` (`71,43 req/s`, `1 008` iterações)
- **Checks funcionais:** **`100,00%`** (`4 381 / 4 381`)
- **Erros HTTP / `5xx`:** **`0,00%`** (`0 / 4 381`)

| Métrica / SLO | Limite (SLO) | Medido (`med` / `avg` / `p95`) | Resultado |
| :--- | :---: | :---: | :---: |
| `slo02_login_duration` (`POST /api/auth/login`) | `p(95) <= 1000 ms` | `136,52 ms` / `173,69 ms` / **`455,06 ms`** | **PASSOU ✅** |
| `slo02_register_duration` (`POST /api/auth/register`) | `p(95) <= 1000 ms` | `148,56 ms` / `198,99 ms` / **`528,21 ms`** | **PASSOU ✅** |
| `slo02_rbac_duration` (`GET /api/users/me` + `403` `/api/users`) | `p(95) <= 100 ms` | `10,98 ms` / `17,25 ms` / **`52,25 ms`** | **PASSOU ✅** |
| `slo04_availability_duration` (`GET /api/hubs/availability`) | `p(95) <= 450 ms` | `19,79 ms` / `29,62 ms` / **`86,03 ms`** | **PASSOU ✅** |
| `slo03_server_5xx_rate` | `rate == 0` | **`0,00%`** | **PASSOU ✅** |

#### Execução B — Descoberta prévia (25 logins/registos contínuos em cada iteração, 1 min)
- Com `2 634` pedidos (`100,00%` checks, `0,00%` `5xx`), `SLO-04` manteve-se dentro do limite (`p(95) = 333,45 ms`), mas o p95 de `slo02_login_duration` atingiu **`2,43 s`**, `slo02_register_duration` **`1,88 s`** e o RBAC chegou a **`152,6 ms`** (mediana `27,28 ms`).

---

### 2. Pico Súbito (`180 VUs`), Stress e Recuperação (`performance/k6/slo-spike-stress.js` — `T10` & `SLO-03`)

- **Cenários simultâneos (0–60s):** `140 VUs` mapa/RBAC + `30 VUs` login/registo + `10 VUs` escritas de frota (`PATCH /battery`) = **`180 VUs`** no pico; seguido de `10 VUs` durante **60s** (`60–120s`) para validar recuperação.
- **Total de pedidos:** `11 029` (`90,92 req/s`, `4 414` iterações)
- **Checks funcionais:** **`100,00%`** (`11 027 / 11 027`)

| Métrica / SLO | Limite (SLO) | Medido (`med` / `avg` / `p95`) | Resultado |
| :--- | :---: | :---: | :---: |
| `slo03_server_5xx_rate` (erros sob pico) | `< 1%` | **`0,00%`** (`0 / 10 435`) | **PASSOU ✅** |
| `slo03_recovery_5xx_rate` (erros pós-pico) | `rate == 0` | **`0,00%`** (`0 / 590`) | **PASSOU ✅** |
| `slo03_recovery_availability_duration` (recuperação `<= 60s`) | `p(95) <= 450 ms` | `20,06 ms` / `24,43 ms` / **`51,42 ms`** | **PASSOU ✅** |
| `slo03_peak_duration` (mapa/API durante o pico) | `p(95) < 1000 ms` | `156,24 ms` / `451,86 ms` / **`1,61 s`** | **FALHOU ❌** |
| `slo02_auth_stress_duration` (30 VUs BCrypt em paralelo) | `p(95) < 2000 ms` | `2,86 s` / `2,66 s` / **`6,09 s`** | **FALHOU ❌** |
| `slo06_fleet_write_duration` (`PATCH /battery` com `FOR UPDATE`) | `p(95) <= 350 ms` | `553,03 ms` / `673,82 ms` / **`1,73 s`** | **FALHOU ❌** |

---

### 3. Conclusões e Recomendações de QA

1. **Recuperação observada (SLO-03):** Mesmo sob pico de `180` utilizadores simultâneos (`90,9 req/s`) dentro de um contentor de `768 MB`, o backend teve **zero erros `5xx`** e apresentou `p(95) = 51,42 ms` nos 60 s pós-pico. O agregado não determina o instante de recuperação.
2. **Hipótese a verificar.** O custo do BCrypt pode contribuir para a latência das autenticações. Os tempos de resposta, por si só, não identificam a causa.
3. **Limite da análise.** Medir o p95 de reservas exigiria várias bicicletas dedicadas e uma amostra suficiente de reservas bem-sucedidas.
