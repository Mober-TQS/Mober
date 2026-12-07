# SCRUM-120: Supervisão de tickets de manutenção (US-ADM-02)

> **Épico:** 7 — Gestão de Avarias e Manutenção.
> **História:** como administrador da Mober, quero supervisionar todos os tickets abertos e gerir exceções urgentes, para garantir que nenhum ticket fica esquecido e os SLAs são cumpridos.

Fora do âmbito: assumir (US-OP-01) e concluir (US-OP-02) tickets, e criá-los por reporte (US-EST-08) ou telemetria. O modelo já prevê as três origens e o estado `CONCLUIDO`.

## Regras de negócio

| ID | Regra | Parâmetros e limites |
| :--- | :--- | :--- |
| **BR-MAN-01** | Criar um ticket exige bicicleta, tipo (`AVARIA`, `ACIDENTE` ou `REVISAO_PREVENTIVA`) e descrição. Nasce `ABERTO`, sem responsável. | Descrição: **1 e 1000 caracteres aceites**, vazia ou 1001 dá 400. `RECOLHA_NAO_DEVOLVIDA` dá 400 (exige um período de uso). Bicicleta inexistente dá 404. |
| **BR-MAN-02** | A bicicleta tem de estar `DISPONIVEL` ou `MANUTENCAO`. | Outro estado dá 409. |
| **BR-MAN-03** | No máximo um ticket por concluir de cada tipo por bicicleta. A bicicleta é bloqueada na base de dados durante a criação. | Repetido dá 409, mesmo com pedidos simultâneos. |
| **BR-MAN-04** | `AVARIA` e `ACIDENTE` marcam a bicicleta com impedimento por avaria: deixa de ser elegível, mas mantém o estado e o hub, para o operador saber onde está. | `REVISAO_PREVENTIVA` não impede. O impedimento é retirado ao concluir o ticket (US-OP-02). |
| **BR-MAN-05** | Prazo de 24 h desde a criação. `EM_RISCO` quando faltam 4 h ou menos; `ATRASADO` depois do prazo. Concluído: `CUMPRIDO` ou `INCUMPRIDO`. É calculado em cada leitura. | 4 h exatas: em risco; prazo exato: em risco; 1 s depois: atrasado. Configurável em `mober.tickets.sla` e `mober.tickets.risk-window`. |
| **BR-MAN-06** | Atribuir a um operador com a conta ativa passa o ticket a `EM_CURSO`. Pode reatribuir-se até ser concluído. | Outro role, conta suspensa ou ticket concluído dá 409; ticket ou operador inexistente dá 404. |
| **BR-MAN-07** | Só o administrador usa estas rotas. | Sem token dá 401; outros roles, 403. |

## API

| Método | Rota | Corpo | Respostas |
| :--- | :--- | :--- | :--- |
| GET | `/api/tickets?status=&sla=` | — | 200 (por concluir primeiro, por prazo), 400 |
| POST | `/api/tickets` | `fleetId`, `type`, `description` | 201, 400, 404, 409 |
| PATCH | `/api/tickets/{id}/assignee` | `operatorId` | 200, 400, 404, 409 |

A página do administrador é `admin-tickets.html`.

## Testes

| Tipo | Ficheiros |
| :--- | :--- |
| Unitários | `TicketTest`, `TicketServiceTest`, `TicketPropertiesTest` |
| Camada web | `TicketControllerTest` |
| Concorrência (PostgreSQL) | `TicketConcurrencyIT` |
| Browser (Playwright) | `TicketWebIT` |
| Aceitação (Cucumber) | `gestao_de_tickets.feature`, `TicketSteps` |
