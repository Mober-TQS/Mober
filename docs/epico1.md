# Épico 1: Gestão de Utilizadores e Autenticação

Backend REST (US-ADM-03), com registo, login por **JWT**, permissões por **role** e gestão de contas. Não há frontend.

## Roles

| Role | Como se obtém | Pode |
| :--- | :--- | :--- |
| `COURIER` (estafeta) | Registo público ou criado por um admin | Ver o perfil e renovar a sessão |
| `OPERATOR` (operador de terreno) | Atribuído por um admin | O mesmo, por agora |
| `ADMIN` | Variáveis de ambiente (o primeiro) ou atribuído por um admin | Também gerir contas |

## API

| Método e caminho | Acesso | Corpo | Erros |
| :--- | :--- | :--- | :--- |
| `POST /api/auth/register` | Público | `name`, `email`, `password` | `400`, `409` |
| `POST /api/auth/login` | Público | `email`, `password` | `400`, `401`, `423` (suspensa) |
| `POST /api/auth/refresh` | Autenticado | | `401` |
| `GET /api/users/me` | Autenticado | | `401` |
| `GET /api/users` | `ADMIN` | | `401`, `403` |
| `POST /api/users` | `ADMIN` | `name`, `email`, `password`, `role` | `400`, `401`, `403`, `409` |
| `PATCH /api/users/{id}` | `ADMIN` | `role`, `suspended` | `400`, `401`, `403`, `404`, `409` (própria conta) |

Pedidos protegidos levam `Authorization: Bearer <token>`. Para experimentar: `http://localhost:8080/swagger-ui.html` (instruções de arranque no [README](../README.md)).

## Regras a saber

* O token dura **12 h**; só se renova enquanto for válido.
* Role e suspensão são lidos da **base de dados em cada pedido**: as mudanças têm efeito imediato.
* Passwords guardadas com **BCrypt** (8 a 72 caracteres, máximo 72 bytes). O email não distingue maiúsculas.
* O registo público ignora o `role` pedido.
* Um token inválido dá `401`, mesmo numa rota pública.

## Código

Em `backend/src/main/java/pt/ua/tqs/mober/`:

* `user/SecurityConfig`: regras de acesso, JWT e primeiro admin.
* `user/AuthController`: login e renovação.
* `user/UserController`: registo, perfil e gestão de contas.
* `user/User`, `Role`, `UserRepository`: dados (PostgreSQL).
* `OpenApiConfig`: Swagger.

Rotas novas exigem autenticação por omissão; para limitar por role, acrescentar a regra em `SecurityConfig`, antes de `anyRequest()`. Um role novo obriga a alterar à mão a restrição `users_role_check` em bases de dados já criadas.

## Configuração

| Variável | Por omissão |
| :--- | :--- |
| `MOBER_ADMIN_EMAIL`, `MOBER_ADMIN_PASSWORD` | Não cria admin |
| `MOBER_JWT_SECRET` (mínimo 32 bytes) | Aleatório: os tokens morrem ao reiniciar |
| `DB_URL`, `DB_USER`, `DB_PASSWORD` | PostgreSQL do `docker-compose.yml` |

## Testes

`cd backend && ./mvnw clean verify` (precisa do Docker). Testes deste épico:

| Testes | Verificam |
| :--- | :--- |
| 3 `AuthIT` | Hash, limite do BCrypt, tokens falsificados ou expirados |
| 2 `OpenApiIT` | Swagger acessível |
| 2 restantes | Arranque e `/api/status` |

Os 13 cenários Cucumber que verificavam registo, login, renovação, permissões e suspensão foram retirados: o BDD fica reservado aos testes *end-to-end*, quando existir frontend. Esse comportamento ainda não tem testes noutra camada (por fazer).

**Xray:** em `dev` e `main`, o CI envia os resultados do `AuthIT` (requer os secrets `XRAY_CLIENT_ID` e `XRAY_CLIENT_SECRET`). Os testes Xray `@TEST_` dos cenários retirados deixam de receber execuções. Para cenários novos, ver [xray_workflow.md](sqa/xray_workflow.md).

## Por fazer

* Logout, revogação de tokens e limite à renovação da sessão.
* Limite de tentativas de login (SLO-02).
* HTTPS e restringir o Swagger em produção.
* Migrações de base de dados (hoje `ddl-auto=update`).
* Medir os tempos do SLO-02.
* Vistas por perfil, quando houver frontend.
