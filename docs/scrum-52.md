# SCRUM-52: Criação de hubs e bicicletas no sistema (US-ADM-01)

> **Épico:** 2 — Gestão de Hubs e Inventário de Frota.
> **História:** como administrador da Mober, quero registar novos hubs e novos veículos no sistema, bem como desativar, reativar ou retirar definitivamente bicicletas (`RETIRADA`), para gerir o inventário total da frota.

O ciclo de vida da bicicleta está definido em [estados-bicicleta](base_de_dados/estados-bicicleta/estados-bicicleta.md) e os conceitos em [Modelo.md](base_de_dados/dominio/Modelo.md). Esta história implementa apenas as transições administrativas; as restantes (reserva, viagem, avaria) pertencem a outros épicos, mas a máquina de estados já as codifica todas.

## Como os critérios de aceitação se traduzem em estados

| Critério de aceitação | Transição |
| :--- | :--- |
| Registar bicicleta | registo → `DISPONIVEL`, num hub com vaga |
| Desativar temporariamente | `DISPONIVEL` → `MANUTENCAO` (liberta a vaga do hub) |
| Ativar | `MANUTENCAO` → `DISPONIVEL`, indicando um hub com vaga |
| Retirar definitivamente | `DISPONIVEL` ou `MANUTENCAO` → `RETIRADA` (estado final, liberta a vaga) |

Não existe um estado `INATIVA`: desativar temporariamente é colocar a bicicleta em `MANUTENCAO`, como no diagrama de estados da equipa.

## Regras de negócio

| ID | Regra | Parâmetros e limites |
| :--- | :--- | :--- |
| **BR-INV-01** | Um hub tem identificador, nome, localização e capacidade obrigatórios e nasce ativo. | Identificador `^[A-Za-z0-9_-]{1,64}$`, único (409). Nome até 100 caracteres, único sem distinguir maiúsculas (409). Latitude entre -90 e 90 e longitude entre -180 e 180 (90 aceite, 90,0001 recusado). Capacidade inteira: **0 recusada, 1 aceite**. |
| **BR-INV-02** | A bicicleta tem identificador de frota obrigatório, único e imutável (o mesmo que o simulador usa em `vehicleId`). | Mesmo formato do hub: **64 caracteres aceite, 65 recusado**, `/` recusado. Duplicado dá 409. |
| **BR-INV-03** | A bicicleta é registada num hub existente e ativo e começa em `DISPONIVEL`, com bateria desconhecida. | Hub inexistente dá 404; hub inativo dá 409. A bateria só é conhecida após a primeira leitura de telemetria. |
| **BR-INV-04** | Uma bicicleta só entra num hub com vaga. `vagas livres = capacidade − bicicletas que ocupam um lugar nesse hub`. A verificação e a atribuição são atómicas. | Capacidade 3: **2 ocupadas aceita, 3 ocupadas dá 409**. Aplica-se ao registo e à reativação. |
| **BR-INV-05** | Desativar: só `DISPONIVEL` → `MANUTENCAO`. A bicicleta deixa o hub na mesma operação. | Qualquer outra origem dá 409. |
| **BR-INV-06** | Ativar: só `MANUTENCAO` → `DISPONIVEL`, com hub de destino com vaga e sem impedimento por avaria. | Sem hub dá 400; hub cheio ou inativo dá 409. A bateria pode ser inferior ao mínimo: fica `DISPONIVEL` mas não elegível. |
| **BR-INV-07** | Retirar: só `DISPONIVEL` ou `MANUTENCAO` → `RETIRADA`. Estado final: liberta a vaga e nunca mais volta a ser atribuída. | Origem `RESERVADA`, `EM_USO`, `SUSPEITA_AVARIA` ou `RETIRADA` dá 409. Não existe eliminação física. |
| **BR-INV-08** | Elegibilidade para reserva ou levantamento, distinta do estado: `DISPONIVEL`, num hub, bateria **conhecida e ≥ 75 %** e sem impedimento por avaria. | Bateria desconhecida ou 74 % não é elegível; 75 % é. O mínimo é configurável (valor inicial 75). |
| **BR-INV-09** | Só o administrador cria hubs e bicicletas e altera o estado. Administrador e operador consultam. | Sem token dá 401; estafeta ou operador a escrever dá 403. |
| **BR-INV-10** | Pelo pedido administrativo só se pode pedir `MANUTENCAO`, `DISPONIVEL` ou `RETIRADA`. | Pedir `RESERVADA`, `EM_USO` ou `SUSPEITA_AVARIA` dá 400: esses estados pertencem aos fluxos de reserva, viagem e avaria. |

## Transições codificadas na máquina de estados (12)

`DISPONIVEL` → `RESERVADA`, `EM_USO`, `MANUTENCAO`, `RETIRADA`;
`RESERVADA` → `DISPONIVEL`, `EM_USO`;
`EM_USO` → `DISPONIVEL`, `SUSPEITA_AVARIA`, `MANUTENCAO`;
`SUSPEITA_AVARIA` → `MANUTENCAO`;
`MANUTENCAO` → `DISPONIVEL`, `RETIRADA`;
`RETIRADA` → nenhuma.

Das 36 combinações origem × destino, 12 são permitidas e 24 recusadas (incluindo passar de um estado para ele próprio).

## API

Todas as rotas exigem token Bearer. Escrita só para `ADMIN`; leitura para `ADMIN` e `OPERATOR`.

| Método | Rota | Corpo | Respostas |
| :--- | :--- | :--- | :--- |
| POST | `/api/hubs` | `identifier`, `name`, `latitude`, `longitude`, `capacity` | 201 com `Location`, 400, 409 |
| GET | `/api/hubs`, `/api/hubs/{identifier}` | — | 200 (com `occupied` e `freeSlots`), 404 |
| POST | `/api/bicycles` | `fleetId`, `hubIdentifier` | 201, 400, 404, 409 |
| GET | `/api/bicycles?status=&hub=`, `/api/bicycles/{fleetId}` | — | 200 (com `eligibleForBooking`), 404 |
| PATCH | `/api/bicycles/{fleetId}/status` | `status` (`MANUTENCAO`, `DISPONIVEL` ou `RETIRADA`) e `hubIdentifier` (obrigatório ao ativar) | 200, 400, 404, 409 |

Os campos e as rotas seguem a convenção da API já existente (`/api/users`, campos em inglês); os valores dos estados são os dos documentos (`DISPONIVEL`, `RETIRADA`, …).

## Implementação

- Pacote `pt.ua.tqs.mober.fleet`: `BicycleStatus` (máquina de estados), `Hub`, `Bicycle`, repositórios, `FleetService` e os controladores. As regras de acesso estão em `SecurityConfig`.
- **Máquina de estados**: `BicycleStatus.canTransitionTo` codifica as 12 transições do diagrama. O `FleetService` acrescenta as origens que o administrador pode usar (`ADMIN_SOURCES`): por exemplo, `EM_USO → MANUTENCAO` existe no diagrama mas exige a recolha confirmada pelo operador, por isso não é possível por este endpoint.
- **Capacidade atómica**: o hub é lido com bloqueio pessimista (`findByIdentifierForUpdate`) antes de contar a ocupação e inserir ou mover a bicicleta.
- **Bateria**: fica desconhecida no registo e só a telemetria a preenche, para a elegibilidade nunca depender de um valor inventado.
- **Nunca se apaga**: não existe `DELETE`; a retirada é um estado final.

## Testes

| Tipo | Ficheiros | O que cobre |
| :--- | :--- | :--- |
| Unitários (JUnit 5, sem base de dados) | `BicycleStatusTest`, `BicycleTest` | Matriz de 36 pares origem × destino; elegibilidade (bateria desconhecida, 74 %, 75 %, hub, avaria) |
| Unitários (Mockito) | `FleetServiceTest` | BR-INV-01 a BR-INV-07 e BR-INV-10, incluindo capacidade 2/3 aceite e 3/3 recusada |
| BDD (Cucumber, PostgreSQL via Testcontainers) | `gestao_de_frota.feature`, `FleetSteps` | 40 cenários `@REQ_SCRUM-52` com tags `@BR-INV-xx`: API real, segurança e valores-limite |
| Integração (Failsafe, PostgreSQL) | `FleetConcurrencyIT` | Pedidos simultâneos para a última vaga; nome de hub único sem distinguir maiúsculas |

Os testes que precisam de base de dados usam o PostgreSQL descartável que o `TestDatabaseConfig` já define; os que testam regras puras não usam nenhuma.

Os cenários novos ainda não têm as tags `@TEST_SCRUM-xx` do Xray: seguir [xray_workflow.md](sqa/xray_workflow.md) (`./backend/xray-import.sh`, que pede as credenciais) e acrescentá-las.
