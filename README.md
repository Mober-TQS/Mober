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

`GET /api/hubs/availability` requer um token válido e devolve uma lista de postos ativos, cada um com `id`, `name`, `latitude`, `longitude`, `availableCount` e `bikes` (lista de objetos com `id` e `battery`). A contagem e a lista incluem apenas bicicletas elegíveis; um posto sem bicicletas elegíveis tem contagem zero e lista vazia. O mínimo de bateria é configurável pela propriedade `mober.availability.minimum-battery`, com valor inicial 75.

Os parâmetros opcionais `latitude` e `longitude` devem ser fornecidos em conjunto. Quando presentes, os postos são ordenados por distância em linha reta, devolvida em `distanceKm`; sem eles, `distanceKm` é nulo. Não é aplicado um raio de pesquisa. Coordenadas inválidas produzem `400`.

A consulta lê as tabelas `hubs` e `bikes` em PostgreSQL. As entidades implementam apenas os campos necessários a esta consulta e não substituem a gestão de frota da SCRUM-52. Uma base de dados sem postos devolve uma lista vazia. A implementação usa o esquema criado pelo Hibernate (`ddl-auto=update`); antes de integrar a SCRUM-52, é necessário reconciliar o modelo e definir migrações adequadas para dados existentes.

A bateria é armazenada como `numeric` sem arredondamento a duas casas, para que um valor como 74,995% não seja tratado como 75%. Numa base de desenvolvimento que já tenha a coluna `bikes.nivel_bateria` como `numeric(5,2)`, o Hibernate pode não alterar o tipo automaticamente. Depois de confirmar o esquema e salvaguardar os dados, atualiza-o explicitamente com `ALTER TABLE bikes ALTER COLUMN nivel_bateria TYPE numeric;`. Valores já arredondados anteriormente não podem ser recuperados por esta alteração. Em ambientes partilhados, aplica a alteração por uma migração revista pela equipa.

### Interface do estafeta

Com Node.js instalado, inicia a interface num terminal a partir da raiz:

```bash
cd frontend
npm start
```

Abre `http://127.0.0.1:5173`. O botão **Demonstração** mostra dados de teste claramente identificados; os dados reais requerem iniciar sessão e um backend a correr em `http://localhost:8080`. O servidor local encaminha os pedidos de autenticação e disponibilidade para esse backend; para usar outro endereço HTTP define `MOBER_BACKEND_URL` antes de o iniciar. A sessão fica apenas na memória da página e termina ao recarregá-la. O mapa usa Leaflet e imagens OpenStreetMap pela internet; se não carregar, a lista permanece acessível. A localização é opcional e requer autorização no navegador.

Para executar os testes do frontend, usa Node.js 22.13 ou superior e executa `npm ci` e depois `npm test` na pasta `frontend/`. Os testes de interface simulam o DOM, a API e a geolocalização; não substituem a validação num navegador real. O modo de demonstração do frontend não representa disponibilidade real.

Para experimentar a consulta com dados fictícios **persistidos**, existe `backend/examples/availability-demo.sql`. Usa-o apenas numa base de dados local de demonstração, depois de arrancar o backend e criar o esquema. O script exige que as tabelas `hubs` e `bikes` estejam vazias, e não é carregado automaticamente. Por exemplo, para a base do serviço `database` do Compose:

```bash
docker compose exec -T database psql -v ON_ERROR_STOP=1 -U mober -d mober < backend/examples/availability-demo.sql
```

Se configuraste outro utilizador ou outra base de dados, ajusta o comando. Os postos carregados têm nomes começados por `Demo` e não são dados operacionais. Esta carga não implementa a criação e gestão de hubs e bicicletas por administradores.

Para preparar a imagem do frontend para um ambiente de deploy, a partir da raiz:

```bash
docker build -t mober-frontend frontend
```

O contentor escuta por omissão na porta `5173`. Define `MOBER_BACKEND_URL` como a origem HTTP ou HTTPS acessível **a partir do contentor** (por exemplo, `http://backend:8080` se o serviço `backend` existir na mesma rede Docker). `localhost` dentro do contentor refere-se ao próprio contentor, não ao computador anfitrião. O `docker-compose.yml` atual ainda não configura um serviço backend ou frontend; a ligação e a publicação têm de ser integradas no ambiente escolhido pela equipa. O frontend requer internet para o Leaflet e o mapa OpenStreetMap. A geolocalização no ambiente publicado requer HTTPS.

O workflow `frontend-ci.yml` instala as dependências, executa os testes e constrói a imagem em pushes e pull requests. A configuração só será executada no GitHub depois de esta alteração ser enviada; o deploy automático e os checks obrigatórios de branch são configurados separadamente.

Para parar a aplicação, usa `Ctrl+C` no primeiro terminal. Nesse terminal, ainda na pasta `backend/`, executa os testes (precisam do Docker, para o PostgreSQL descartável) e gera o JAR com o mesmo objetivo Maven usado no CI:

```bash
./mvnw clean verify
```

Os cenários de aceitação (Cucumber) estão em `backend/src/test/resources/features/` e o relatório é gerado em `backend/target/cucumber-reports/cucumber.json`. Para os ligar ao Jira, ver o [guia do Xray](docs/sqa/xray_guide.md).

### Autenticação e utilizadores

A explicação da implementação está em [`doc.md`](doc.md).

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

* **Gestão de Projeto & Backlog:** [Jira Backlog]([URL_A_DEFINIR])
* **Ambiente de Produção / Aplicação:** [Möber Deployed Application]([URL_A_DEFINIR])
* **Documentação de Engenharia & APIs:** [OpenAPI / Swagger UI Documentation]([URL_A_DEFINIR])
* **Qualidade de Código & Análise Estática:** [Dashboard do Mober no SonarQube Cloud](https://sonarcloud.io/dashboard?id=Mober-TQS_Mober)
* **Observabilidade & Métricas:** [Grafana & Prometheus Dashboard]([URL_A_DEFINIR])
* **Relatório de Especificação de Produto:** [Product Specification Report (PDF)]([URL_A_DEFINIR])
* **Manual de Garantia de Qualidade:** [Quality Assurance Manual (PDF)]([URL_A_DEFINIR])
