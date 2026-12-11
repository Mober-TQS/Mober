# SCRUM-118: Consulta e assunção de tickets de manutenção (US-OP-01)

> **Épico:** 7 — Gestão de Avarias e Manutenção.  
> **História:** como operador de terreno, quero consultar no meu dashboard as bicicletas com problemas (`MANUTENCAO` ou com impedimento por avaria), os tickets em aberto e o estado dos hubs, podendo selecionar e assumir os tickets que vou resolver, para organizar a minha rota de intervenção na cidade.

Fora do âmbito: registar a reparação e concluir o ticket (`US-OP-02`, `SCRUM-119`) e criar tickets por reporte (`US-EST-08`) ou telemetria.

## Regras de negócio

| ID | Regra | Parâmetros e limites |
| :--- | :--- | :--- |
| **BR-MAN-08** | O operador (`OPERATOR`) pode consultar os tickets (`GET /api/tickets`), as bicicletas (`GET /api/bicycles`) e o estado dos hubs (`GET /api/hubs`), permitindo ver os tickets em aberto, os seus tickets em curso e os veículos com problemas. | Suporta filtros opcionais `?status=` e `?sla=` nos tickets; ordenado por urgência (por concluir primeiro, prazo mais próximo). |
| **BR-MAN-09** | Um operador ativo pode assumir um ou mais tickets `ABERTO` (`PATCH /api/tickets/{id}/claim`). O ticket passa a `EM_CURSO` com o próprio operador como responsável. | Devolve `200 OK` com o ticket atualizado. |
| **BR-MAN-10** | Só é possível assumir um ticket `ABERTO`. Se já estiver `EM_CURSO` ou `CONCLUIDO`, devolve `409 Conflict`. O ticket é bloqueado na base de dados durante a operação (`FOR UPDATE`), garantindo que em pedidos simultâneos apenas o primeiro operador o assume. | Ticket inexistente devolve `404 Not Found`. |
| **BR-MAN-11** | O acesso a `GET /api/tickets` é permitido a `OPERATOR` e `ADMIN`; `PATCH /api/tickets/{id}/claim` é reservado a `OPERATOR`; `POST /api/tickets` e `PATCH /api/tickets/{id}/assignee` mantêm-se exclusivos de `ADMIN`. | Sem token devolve `401`; role sem permissão (ex.: `COURIER`) devolve `403`. |

## API

| Método | Rota | Acesso | Respostas |
| :--- | :--- | :---: | :--- |
| GET | `/api/tickets?status=&sla=` | `OPERATOR`, `ADMIN` | 200, 400, 401, 403 |
| PATCH | `/api/tickets/{id}/claim` | `OPERATOR` | 200, 401, 403, 404, 409 |

A página do operador é `operator-tickets.html`.
