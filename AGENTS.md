# AGENTS.md — Projeto Möber (TQS 2026)

Instruções obrigatórias para agentes de IA e developers que trabalhem neste repositório.

---

## 1. Visão Geral e Estrutura do Repositório

- **Produto:** **Möber** — plataforma *Fleet-as-a-Service* (FaaS) de bicicletas elétricas para **estafetas** de entregas urbanas.
- **`backend/`:** Java 21 + Spring Boot 4.1.2 (Maven Wrapper `./mvnw`), PostgreSQL 17, Spring Security + JWT HS256 (`COURIER`, `OPERATOR`, `ADMIN`), Springdoc OpenAPI (`/swagger-ui.html`).
- **`backend/src/main/resources/static/` & `frontend/`:** Interface web estática (HTML/CSS/JS + Leaflet) servida pelo backend, com testes unitários JS em `frontend/` (Node.js >= 22.13).
- **`simulator/`:** Simulador IoT de frota em Spring Boot que publica telemetria MQTT (Mosquitto em `docker-compose.yml`, cenário `scenarios/mober.yml`).
- **`docs/`:** Especificação (`epicos_mober.md`, `SLOs_mober.md`, `scrum-*.md`), modelos (`docs/models/`) e guias SQA (`docs/sqa/`).

---

## 2. Regras de Domínio Invariantes

Nunca inventar valores diferentes dos acordados pela equipa:
- **Público-alvo:** Exclusivamente estafetas (sem cobrança por minuto).
- **Limiares de bateria:**
  - Elegível para reserva / levantamento: **`>= 75%`** (`mober.fleet.min-battery-percent=75`).
  - Aviso preventivo de bateria baixa: **`15%`**.
  - Corte automático do motor: **`5%`**.
- **Reservas:** Máximo 1 reserva ativa por utilizador e por bicicleta; janela de **30 minutos**; sem reserva de vaga para devolução.
- **Concorrência e integridade:** Operações críticas de estado, capacidade ou reserva usam **bloqueio pessimista** (`FOR UPDATE` na BD) e exceções de domínio mapeadas para `ProblemDetail` (`400`, `404`, `409`).
- **Encapsulamento:** Cada módulo (`user`, `fleet`, `availability`, `maintenance`) mantém as entidades protegidas no pacote, expondo apenas fachadas/serviços necessários entre módulos.

---

## 3. Comandos Oficiais de Build e Teste

Executar sempre antes de abrir ou atualizar um Pull Request:

- **Backend (compilação + unitários + integração Testcontainers + Cucumber + JaCoCo):**
  ```bash
  cd backend && ./mvnw clean verify
  ```
  *(Requer Docker a correr.)*
- **Frontend JS:**
  ```bash
  cd frontend && npm ci && npm test
  ```
- **Simulador:**
  ```bash
  cd simulator && ./mvnw clean verify -Pcontract
  ```
- **Stack completa local:**
  ```bash
  docker compose up -d --build
  ```

---

## 4. Convenções de Código e Testes

- **Idioma:** Identificadores, classes e métodos Java/JS em **inglês**; documentação, UI, mensagens de erro da API e cenários Gherkin em **português**.
- **Separação de testes (Surefire vs. Failsafe):**
  - `*Test.java` (unitários, `@WebMvcTest`, `@DataJpaTest` com H2) correm no Surefire.
  - `*IT.java` (PostgreSQL real via Testcontainers, concorrência, aceitação) correm no Failsafe. Os testes Playwright devem terminar em `*WebIT.java` e só entram no build completo com `./mvnw clean verify -Pe2e` em `backend/`, antes dos merges principais e das releases.
- **BDD & Xray (`PM5` / `T1`):**
  - Ficheiros `.feature` em `backend/src/test/resources/features/` com `# language: pt` e tag da história `@REQ_SCRUM-XX`.
  - Registar cenários novos no Xray via `./backend/xray-import.sh` e colar as tags `@TEST_SCRUM-XX` devolvidas (ver `docs/sqa/xray_workflow.md`).
- **Proibido** apagar, ignorar (`@Disabled`) ou enfraquecer testes ou regras do Quality Gate para forçar o CI a passar.

---

## 5. Fluxo Git, Jira e Definition of Done (DoD)

- **Branches:** Criar sempre a partir de `dev` com o formato `SCRUM-XX-descricao-curta`.
- **Commits e PRs:** Incluir sempre a chave `SCRUM-XX` no início da mensagem de commit e no título do PR.
- **Proteção de branches:** `dev` e `main` estão protegidas contra push direto; toda a alteração entra via **Pull Request** para `dev` (e depois `dev` → `main` para deploy automático na VM `deti-tqs-16.ua.pt`).
- **Critérios mínimos de DoD para aprovar um PR:**
  1. Funcionalidade acompanhada de testes (unitários + integração/BDD quando aplicável).
  2. `Backend CI`, `Frontend CI`, `Simulator CI` (`simulator-ci.yml`) e **SonarCloud Quality Gate** (`sonar.qualitygate.wait=true`) a **verde**.
  3. Revisão e aprovação por pelo menos um colega da equipa (`Q4`).

---

## 6. Política de Uso de IA e Segurança (`AI1`)

- **Zero segredos ou dados pessoais:** Nunca colocar tokens, passwords (`MOBER_JWT_SECRET`, `XRAY_CLIENT_ID`, `XRAY_CLIENT_SECRET`, `.env`) ou dados pessoais reais em prompts, comentários ou código versionado.
- **Controlo humano obrigatório:** Agentes de IA **nunca** fazem `git push --force`, **nunca** aprovam ou dão merge em PRs, e **nunca** alteram código sem validação humana.
- **Responsabilidade e rastreabilidade (`AI3` / `AI4`):** A equipa é integralmente responsável por todo o código gerado com apoio de IA. Sugestões de revisão aceites/rejeitadas (`AI3`) e User Stories desenvolvidas de forma *spec-driven* (`AI4`) devem ser registadas para o **Quality Assurance Manual**.
