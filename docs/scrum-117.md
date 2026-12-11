# SCRUM-117: Reportar avaria durante a viagem (US-EST-08)

> **Épico:** 7 — Gestão de Avarias e Manutenção.
> **História:** como estafeta, quero reportar uma avaria na bicicleta que estou a usar, onde quer que esteja, para terminar a viagem, poder trocar de bicicleta e impedir que outros utilizadores a escolham.

O estafeta **não precisa de levar a bicicleta a um hub**: para na rua, reporta, e a viagem acaba nesse momento. A bicicleta fica em `SUSPEITA_AVARIA` até um operador confirmar o problema e a passar a `MANUTENCAO`.

Para haver uma bicicleta "em uso" que se possa reportar, esta história inclui um **levantamento mínimo**, sempre a partir de uma reserva.

Fora do âmbito: a interface web (fica para depois), a devolução num hub, o pagamento (a US-EST-03 cobra até ao fim da viagem, que aqui fica registado), a recolha e a passagem a `MANUTENCAO` (US-OP-01 e US-OP-02) e a ingestão de telemetria da bicicleta (Épico 4).

## Regras de negócio

| ID | Regra | Parâmetros e limites |
| :--- | :--- | :--- |
| **BR-EST08-01** | O estafeta só levanta a bicicleta da sua reserva ativa, dentro do prazo. | Sem reserva ativa dá 409 (`NO_ACTIVE_RESERVATION`). No instante exato do fim dos 30 minutos a reserva já expirou: dá 409 (`RESERVATION_EXPIRED`) e a bicicleta é libertada logo. |
| **BR-EST08-02** | Ao levantar, a reserva passa a `LEVANTADA`, a bicicleta a `EM_USO` e deixa o hub, libertando a vaga. Nasce uma utilização, com 10 h para devolver, e o seu primeiro período de uso, com a bicicleta, a reserva e o hub de levantamento. | Tudo na mesma transação. |
| **BR-EST08-03** | No máximo uma viagem aberta por estafeta e por bicicleta. | Dá 409 (`RIDE_ALREADY_OPEN`), mesmo com pedidos simultâneos. Durante uma viagem pode reservar outra bicicleta, mas só a levanta depois de a viagem acabar. |
| **BR-EST08-04** | O reporte exige uma descrição. | **1 e 1000 caracteres aceites**; vazia, só com espaços ou com 1001 dá 400. |
| **BR-EST08-05** | A localização é opcional, mas latitude e longitude vêm sempre juntas. | Latitude entre -90 e 90, longitude entre -180 e 180. Só uma das duas, ou fora dos limites, dá 400. Sem GPS o reporte é aceite na mesma. |
| **BR-EST08-06** | Só se reporta a bicicleta da própria viagem aberta. O pedido não indica a bicicleta. | Sem viagem aberta dá 409, o que inclui um segundo reporte da mesma viagem. |
| **BR-EST08-07** | O reporte fecha o período de uso e a utilização, passa a bicicleta a `SUSPEITA_AVARIA`, impede novas reservas, fica gravado com quem reportou e a localização, e cria um ticket `AVARIA`, de origem `REPORTE`, `ABERTO`, sem responsável, com o prazo de 24 h (BR-MAN-05). | Tudo na mesma transação: dois reportes simultâneos criam um só ticket. |
| **BR-EST08-08** | Só estafetas levantam bicicletas e reportam avarias. | Sem token dá 401; outros roles, 403. |

## API

| Método | Rota | Corpo | Respostas |
| :--- | :--- | :--- | :--- |
| POST | `/api/rides` | — | 201 (`id`, `bicycleFleetId`, `hub`, `startedAt`), 401, 403, 409 |
| GET | `/api/rides/me/active` | — | 200, 204 (sem viagem), 401, 403 |
| POST | `/api/fault-reports` | `description`, `latitude`, `longitude` | 201 (`ticketId`, `fleetId`, `status`, `dueAt`), 400, 401, 403, 409 |

A listagem de tickets do administrador (`GET /api/tickets`) passa a devolver também `reporter`, `latitude` e `longitude`, vazios nos tickets criados à mão.

A localização vem hoje do telemóvel do estafeta. Quando o backend receber a telemetria, passa a vir da bicicleta, ficando a do telemóvel como alternativa.

## Dados

Três tabelas novas, que seguem o [modelo relacional](models/erd/erd.md):

| Tabela | No DER | Campos |
| :--- | :--- | :--- |
| `usage` | `UTILIZACAO` | `user_id`, `status` (`ATIVA`, `CONCLUIDA`), `started_at`, `return_due_at`, `ended_at`, `active_user_id` |
| `usage_period` | `PERIODO_USO` | `usage_id`, `bicycle_id`, `reservation_id`, `pickup_hub_id`, `started_at`, `ended_at`, `active_bicycle_id`, `active_usage_id` |
| `fault_report` | `REPORTE_AVARIA` | `user_id`, `bicycle_id`, `type`, `description`, `latitude`, `longitude`, `created_at` |

- `maintenance_ticket` ganha `fault_report_id` e `usage_period_id`, vazios nos tickets criados à mão.
- `reservation.status` passa a aceitar `LEVANTADA`. O Hibernate não atualiza a restrição `CHECK` de uma base já existente (`ddl-auto=update`), por isso o backend corrige-a no arranque.
- Os campos do DER sobre pagamentos, devolução, distância, imagem e recolha ficam para as histórias que os preencham.
- O prazo de devolução vem de `mober.usage.max-duration` (10 h).

## Simplificações face ao modelo de domínio

| Modelo de domínio | Nesta versão |
| :--- | :--- |
| É possível levantar uma bicicleta sem a reservar. | O levantamento exige sempre uma reserva. |
| Depois de um reporte, o período fica aberto até à recolha. | A viagem termina no momento do reporte. |
| Há 30 minutos para continuar com uma substituta na mesma utilização. | Não existe: o estafeta faz uma nova reserva. |
| O estafeta classifica o reporte como avaria ou acidente e pode juntar uma imagem. | É sempre `AVARIA`, sem imagem. |

## Cenários de aceitação

Estão em `backend/src/test/resources/features/`, etiquetados com `@REQ_SCRUM-117` e com a regra que verificam.

### Levantamento

1. O estafeta levanta a bicicleta que reservou: fica `EM_USO`, fora do hub, e a vaga é libertada.
2. Sem reserva ativa não se levanta nada.
3. Não se levanta uma segunda bicicleta durante uma viagem.
4. Um operador não levanta bicicletas.

### Reporte de avaria

1. O estafeta reporta a avaria no meio da rua: a viagem acaba, a bicicleta fica `SUSPEITA_AVARIA` e o administrador vê o ticket com a localização e quem reportou.
2. O reporte sem localização é aceite.
3. Um reporte sem descrição, ou só com metade da localização, é recusado e a viagem continua.
4. Sem viagem aberta não se reporta.
5. Um segundo reporte da mesma viagem é recusado e só existe um ticket.
6. Depois de reportar, o estafeta reserva e levanta outra bicicleta.
7. A bicicleta reportada não pode ser reservada.

## Testes

| Tipo | Ficheiros |
| :--- | :--- |
| Unitários | `RideServiceTest`, `BicycleMaintenanceTest`, `FaultReportServiceTest` |
| Persistência (H2) | `UsageRepositoryTest` |
| Camada web | `RideControllerTest`, `FaultReportControllerTest` |
| Concorrência e restrições (PostgreSQL) | `RideConcurrencyIT`, `FaultReportConcurrencyIT`, `UsageConstraintsIT` |
| Dados gravados em cada passo (PostgreSQL) | `RideFlowIT` |
| Atualização de uma base existente (PostgreSQL) | `ReservationStatusConstraintIT` |
| Aceitação (Cucumber) | `levantamento_de_bicicleta.feature`, `RideSteps`, `reporte_de_avaria.feature`, `FaultReportSteps` |

Sem testes de browser: a interface desta história ainda não existe.
