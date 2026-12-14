# Testes de Carga e Stress com k6 (`SCRUM-107` — `T5` e `T10`)

Estes scripts validam os SLOs definidos em [`docs/SLOs_mober.md`](../../docs/SLOs_mober.md) através de *thresholds* automáticos em **k6**.

## Scripts incluídos

1. **`slo-load.js` (`T5` — Carga Normal vs. SLOs):**
   - `returning_couriers` (20 VUs): login → `/api/status` → `/api/users/me` → `/api/users` (`403`) → `/api/hubs/availability`.
   - `new_registrations` (5 VUs): registo de conta nova (`POST /api/auth/register`) → login → mesmo fluxo autenticado.
   - Valida `SLO-02` (`login/register <= 1000ms` p95, `RBAC <= 100ms` p95), `SLO-03` (`5xx == 0`) e `SLO-04` (`mapa <= 450ms` p95).
   - Suporta `TEST_RESERVATIONS=true` para validar também `POST /api/reservations` (`SLO-05 <= 500ms` p95).

2. **`slo-spike-stress.js` (`T10` — Pico Súbito de 180 VUs e Recuperação `SLO-03`):**
   - `couriers_map_peak` (140 VUs): `/api/status`, `/api/users/me` e `/api/hubs/availability`.
   - `auth_cpu_stress` (30 VUs): `POST /api/auth/login` e `POST /api/auth/register` (saturação CPU/BCrypt).
   - `fleet_locks_stress` (10 VUs): `GET /api/hubs` e `PATCH /api/bicycles/{fleetId}/battery` (se `ADMIN_PASSWORD` for definido, testa locks `FOR UPDATE` e `SLO-06 <= 350ms`).
   - `recovery_check` (60s pós-pico): valida recuperação `<= 450ms` (p95) e zero `5xx`.

## Como executar localmente (com Docker)

1. Arrancar a stack na raiz do repositório:
   ```bash
   docker compose up -d --build database backend
   ```
2. Carregar os dados de demonstração (apenas se as tabelas `hub` e `bicycle` estiverem vazias):
   ```bash
   docker compose exec -T database psql -v ON_ERROR_STOP=1 -U mober -d mober < backend/examples/availability-demo.sql
   ```
3. Correr o teste de carga normal (`T5`):
   ```bash
   docker run --rm -i -e BASE_URL=http://host.docker.internal:8080 grafana/k6 run - < performance/k6/slo-load.js
   ```
4. Correr o teste de pico e recuperação (`T10`):
   ```bash
   docker run --rm -i -e BASE_URL=http://host.docker.internal:8080 grafana/k6 run - < performance/k6/slo-spike-stress.js
   ```

## Como executar contra o staging

O staging corre na VM, na porta `8081` (ver [`docs/sqa/deployment.md`](../../docs/sqa/deployment.md), secção 6). É preciso estar na rede da UA ou com a VPN ligada.

> **Nunca uses a porta `8080` da VM.** É a produção: os testes criam contas que ficariam na base de dados real.

```bash
docker run --rm -i --network host -e BASE_URL=http://deti-tqs-16.ua.pt:8081 grafana/k6 run - < performance/k6/slo-load.js
```

- O `slo-spike-stress.js` corre da mesma forma, mas satura o CPU da VM, que também é o da produção. Combina antes com o grupo.
- Os tempos incluem a rede (e a VPN) e a carga da produção. Regista essas condições junto dos resultados: não são comparáveis com os de uma execução local.

> **Nota:** Se `k6` estiver instalado localmente, pode usar-se diretamente `k6 run performance/k6/slo-load.js` (usa `http://localhost:8080` por omissão).
