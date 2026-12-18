# Möber

[![Backend CI](https://github.com/Mober-TQS/Mober/actions/workflows/backend-ci.yml/badge.svg?branch=main)](https://github.com/Mober-TQS/Mober/actions/workflows/backend-ci.yml)

## 1. Project Abstract

O **Möber** é uma plataforma de mobilidade suave no modelo *Fleet-as-a-Service* (FaaS), projetada especificamente para responder às exigências operacionais de estafetas de entregas urbanas (trabalhadores de plataformas como a Uber
Eats). Ao contrário de sistemas urbanos convencionais focados em deslocações esporádicas, o Möber oferece um serviço contínuo orientado a turnos de trabalho prolongados e sem interrupções.

### Executar o backend

Com o JDK 21 e o Docker instalados, executa a partir da raiz do repositório:

```bash
docker compose up -d database
cd backend
export MOBER_ADMIN_EMAIL=admin@mober.pt
read -rs -p "Password do administrador: " MOBER_ADMIN_PASSWORD && export MOBER_ADMIN_PASSWORD
./mvnw spring-boot:run
```

| Variável de ambiente | Para quê |
| :--- | :--- |
| `MOBER_ADMIN_EMAIL`, `MOBER_ADMIN_PASSWORD` | Criam o primeiro administrador no arranque, caso o email ainda não exista (usa uma password forte, com pelo menos 8 caracteres e no máximo 72 bytes). |
| `MOBER_JWT_SECRET` | Segredo de assinatura dos JWT (mínimo 32 bytes). Se não for definido, é gerado um aleatório e os tokens deixam de ser válidos quando a aplicação reinicia. Obrigatório em produção. |
| `DB_URL`, `DB_USER`, `DB_PASSWORD` | Ligação ao PostgreSQL. Por omissão, a base de dados do `docker-compose.yml`. |

Com a aplicação em execução, consulta o estado num segundo terminal:

```bash
curl -i http://localhost:8080/api/status
```

A resposta esperada tem o código HTTP `200` e o corpo JSON `{"status":"ok"}`.

Para explorar e testar os endpoints interativamente no browser, abre o Swagger UI em `http://localhost:8080/swagger-ui.html` (usa o botão **Authorize** para colar o token JWT obtido no login).

### Consulta de disponibilidade dos postos (em desenvolvimento)

`GET /api/hubs/availability` requer um token válido e devolve uma lista de postos ativos, cada um com `identifier`, `name`, `latitude`, `longitude`, `availableCount` e `bikes` (lista de objetos com `fleetId` e `battery`). A contagem e a lista incluem apenas bicicletas elegíveis; um posto sem bicicletas elegíveis tem contagem zero e lista vazia. O mínimo de bateria é configurável pela propriedade `mober.fleet.min-battery-percent`, com valor inicial 75.

Os parâmetros opcionais `latitude` e `longitude` devem ser fornecidos em conjunto. Quando presentes, os postos são ordenados por distância em linha reta, devolvida em `distanceKm`; sem eles, `distanceKm` é nulo. A API não aplica um raio de pesquisa; o frontend filtra os resultados localmente. Coordenadas inválidas produzem `400`.

A consulta lê as tabelas `hub` e `bicycle` do modelo da SCRUM-52. Uma base sem postos devolve uma lista vazia. O Hibernate usa `ddl-auto=update`; dados das antigas tabelas `hubs` e `bikes` não são migrados automaticamente. Preserva-os e define uma migração revista se forem necessários.

A bateria usa `numeric(5,2)`, conforme o modelo da SCRUM-52. Valores com mais de duas casas podem ser arredondados na persistência; a elegibilidade é calculada sobre o valor persistido.

### Interface web

As páginas são servidas pelo próprio backend (`backend/src/main/resources/static/`): abre `http://localhost:8080` e inicia sessão. O estafeta entra no mapa (`map.html`), o administrador na gestão de contas e o operador nos tickets (`operator-tickets.html`). O administrador e o operador gerem hubs e bicicletas em **Frota** (`fleet.html`, ver [SCRUM-352](docs/scrum-352.md)). A sessão é partilhada por todas as páginas do mesmo separador.

O mapa usa Leaflet e imagens OpenStreetMap pela internet; se não carregar, a lista permanece acessível. A localização é opcional, requer autorização no navegador e, fora de `localhost`, HTTPS. Quando utilizada, a interface mostra inicialmente postos até 5 km em linha reta; o utilizador pode alterar o raio ou escolher ver todos. Sem localização, mostra todos os postos. A preferência dura apenas enquanto a página estiver aberta.

Os testes JavaScript das páginas estão em `frontend/`: usa Node.js 22.13 ou superior e executa `npm ci` e depois `npm test` nessa pasta. Simulam o DOM, a API e a geolocalização.

Para experimentar a consulta com dados fictícios **persistidos**, existe `backend/examples/availability-demo.sql`. Usa-o apenas numa base de dados local de demonstração, depois de arrancar o backend e criar o esquema. O script exige que as tabelas `hub` e `bicycle` estejam vazias, e não é carregado automaticamente. Por exemplo, para a base do serviço `database` do Compose:

```bash
docker compose exec -T database psql -v ON_ERROR_STOP=1 -U mober -d mober < backend/examples/availability-demo.sql
```

Se configuraste outro utilizador ou outra base de dados, ajusta o comando. Os postos carregados têm nomes começados por `Demo` e não são dados operacionais. Para criar e gerir hubs e bicicletas usa a página **Frota**.

O workflow `frontend-ci.yml` instala as dependências e executa os testes JavaScript em pushes e pull requests.

Para parar a aplicação, usa `Ctrl+C` no primeiro terminal. Nesse terminal, ainda na pasta `backend/`, executa os testes (precisam do Docker, para o PostgreSQL descartável) e gera o JAR com o mesmo objetivo Maven usado no CI:

```bash
./mvnw clean verify
```

O build normal exclui os testes Playwright (`*WebIT.java`). Antes dos merges principais e das releases, executa a suite completa em `backend/`, com Docker e as dependências do Chromium disponíveis.

```bash
./mvnw clean verify -Pe2e
```

O perfil `e2e` acrescenta uma execução do Failsafe para os testes de navegador. O resumo dessa execução fica em `target/failsafe-reports/e2e-summary.xml`.

Os testes de navegador correm automaticamente nos Pull Requests para `main`. Para os executar noutra branch, abre **Actions → E2E Playwright → Run workflow**, escolhe a branch e confirma a execução. O GitHub disponibiliza esta opção quando [o workflow existe na branch predefinida](https://docs.github.com/en/actions/how-tos/manage-workflow-runs/manually-run-a-workflow). O artefacto `e2e-playwright` conserva os relatórios do Failsafe e as capturas de falhas disponíveis durante 14 dias.

Para reproduzir localmente a seleção de testes da pipeline, em `backend/`:

```bash
./mvnw clean test-compile -Pe2e failsafe:integration-test@playwright failsafe:verify@playwright
```

O perfil também verifica a acessibilidade (T8) no login, registo, perfil, gestão de contas, mapa com bicicletas e com reserva, nas duas páginas de tickets, nas tarifas e na frota. O axe-core aplica as regras automáticas WCAG 2.0 e 2.1 dos níveis A e AA. Violações graves ou críticas fazem falhar o teste. Procura `Revisão manual` nos registos para identificar resultados inconclusivos. A análise não inclui os controlos externos do Leaflet, bloqueados nos testes.

Em separado, os testes medem os links e controlos de formulário apresentados numa janela de 390 × 844 px (mínimo de 44 × 44 px) e percorrem o login só com o teclado. A navegação por teclado nos restantes fluxos requer verificação adicional.

Para criar um teste de navegador, estende `BrowserSupport` em `support.web`. Cada teste recebe uma página isolada (`page`). Usa `newSession()` para outro utilizador e `locateAt(latitude, longitude)` antes de abrir o mapa para definir a localização da sessão principal. Os pedidos externos são bloqueados, mantendo a API local real. Reutiliza `LoginPage` e `MapPage` para as ações e mantém as verificações no teste. Se o teste ou a sua preparação (`@BeforeEach`) falhar, procura as capturas de ecrã em `target/e2e/`.

Os cenários de aceitação (Cucumber) estão em `backend/src/test/resources/features/` e o relatório é gerado em `backend/target/cucumber-reports/cucumber.json`. Para os ligar ao Jira, ver o [guia do Xray](docs/sqa/xray_workflow.md).

### Autenticação e utilizadores

Os pedidos protegidos levam o cabeçalho `Authorization: Bearer <token>`. Os tokens são válidos durante 12 horas.

| Método e caminho | Acesso | Descrição |
| :--- | :--- | :--- |
| `POST /api/auth/register` | Público | Cria uma conta de estafeta (`name`, `email`, `password`). |
| `POST /api/auth/login` | Público | Devolve `token`, `expiresAt` e `user` (com o `role`). `401` se as credenciais forem inválidas, `423` se a conta estiver suspensa. |
| `POST /api/auth/refresh` | Autenticado | Troca um token ainda válido por um novo. |
| `GET /api/users/me` | Autenticado | Perfil da conta ativa. |
| `GET /api/users` | `ADMIN` | Lista as contas. |
| `POST /api/users` | `ADMIN` | Cria uma conta com um `role`: `COURIER`, `OPERATOR` ou `ADMIN`. |
| `PATCH /api/users/{id}` | `ADMIN` | Altera o `role` e/ou `suspended` de outra conta. |

---

## 2. Project Team

Todos os membros da equipa desempenham ativamente a função de **Developer**, acumulando as responsabilidades de liderança e garantia de qualidade definidas no âmbito da metodologia de engenharia de software do projeto:

| Nome | Número Mec. | Papel |
| :--- | :---: | :--- |
| `Vitalie Bologa` | `107854` | **Team Coordinator** |
| `Tiago Costa` | `125943` | **Product Owner** |
| `Filipe Nogueira` | `119495` | **QA Engineer** |
| `Margarida Cardoso` | `125799` | **DevOps Master** |

---

## 3. Project Bookmarks

* **Gestão de Projeto & Backlog:** [Jira Backlog](https://tqs-team.atlassian.net/jira/software/projects/SCRUM/boards/1/backlog)
* **Ambiente de Produção / Aplicação:** [Möber Deployed Application](http://deti-tqs-16.ua.pt:8080/api/status) (acessível na rede da UA ou por VPN; ver o [guia de deployment](docs/sqa/deployment.md))
* **Documentação de Engenharia & APIs:** [OpenAPI / Swagger UI Documentation](http://deti-tqs-16.ua.pt:8080/swagger-ui.html)
* **Qualidade de Código & Análise Estática:** [Dashboard do Mober no SonarQube Cloud](https://sonarcloud.io/dashboard?id=Mober-TQS_Mober)
* **Observabilidade & Métricas:** após abrir o túnel SSH, consultar [Grafana em staging](http://127.0.0.1:13001/d/mober-golden-signals) · [Grafana em produção](http://127.0.0.1:13000/d/mober-golden-signals) · [Guia de acesso e diagnóstico](docs/sqa/deployment.md#monitorização)
* **Relatório de Especificação de Produto:** [Product Specification Report (PDF)](<docs/TQS26- Product Specs report.pdf>) · [Fonte (DOCX)](<docs/TQS26- Product Specs report.docx>)
* **Manual de Garantia de Qualidade:** [Quality Assurance Manual (PDF)](<docs/TQS26- Quality Manual report.pdf>) · [Fonte (DOCX)](<docs/TQS26- Quality Manual report.docx>) · [Google Doc](https://docs.google.com/document/d/1ZNN8qnKFtnQjabtKNF65qaUYTedEOUJO023LF8feGOY/edit)
* **Apresentação final:** [Apresentação (PDF)](docs/presentation.pdf)
