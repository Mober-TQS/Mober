# Resultados dos Testes de Carga e Stress (k6) — `SCRUM-107`

> **Data da execução:** 08/12/2026  
> **Ambiente:** Docker Compose local (`mober-database` PostgreSQL 17 + `mober-backend` Java 21 / Spring Boot 4.1.2 com `mem_limit: 768m`), alimentado com `backend/examples/availability-demo.sql` (4 hubs, 5 bicicletas).  
> **Ferramenta:** `grafana/k6:latest`

---

## 1. Carga Normal vs. SLOs (`performance/k6/slo-load.js` — `T5`)

### Execução A — Carga realista (20 estafetas com reutilização de JWT + 5 novos registos em paralelo, 1 min)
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

### Execução B — Descoberta prévia (25 logins/registos contínuos em cada iteração, 1 min)
- Com `2 634` pedidos (`100,00%` checks, `0,00%` `5xx`), `SLO-04` manteve-se dentro do limite (`p(95) = 333,45 ms`), mas a saturação de CPU causada pelo hashing **BCrypt** em logins contínuos fez `slo02_login_duration` atingir **`2,43 s`**, `slo02_register_duration` **`1,88 s`** e degradou colateralmente o RBAC para **`152,6 ms`** (mediana `27,28 ms`).

---

## 2. Pico Súbito (`180 VUs`), Stress e Recuperação (`performance/k6/slo-spike-stress.js` — `T10` & `SLO-03`)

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

## 3. Conclusões e Recomendações de QA

1. **Robustez e recuperação excelentes (`SLO-03`):** Mesmo sob pico de `180` utilizadores simultâneos (`90,9 req/s`) dentro de um contentor de `768 MB`, o backend teve **zero erros `5xx`** e recuperou imediatamente (`p(95) = 51,42 ms` nos 60s pós-pico).
2. **Gargalo principal identificado (`BCrypt` + CPU):** 30 utilizadores a autenticar/registar em paralelo saturam a CPU com hashing BCrypt (`6,09 s` p95), criando fila que arrasta também a latência `p(95)` dos pedidos de mapa (`1,61 s`) e de escrita na frota (`1,73 s`).
3. **Ações recomendadas:**
   - Avaliar o dimensionamento de CPU/pool HikariCP no ambiente de produção (`deti-tqs-16.ua.pt`).
   - Quando `SCRUM-54` (`POST /api/reservations`) entrar em `dev`, voltar a correr `slo-load.js` com `TEST_RESERVATIONS=true` para validar o `SLO-05` (`<= 500 ms`).
