# SCRUM-119: Registar a reparação e fechar o ticket (US-OP-02)

> **Épico:** 7 — Gestão de Avarias e Manutenção.
> **História:** como operador de terreno, quero registar a reparação de uma bicicleta e fechar o ticket de manutenção que assumi, para a voltar a disponibilizar aos estafetas dentro do SLA.

Fora do âmbito: o administrador fechar tickets, bicicletas irreparáveis (a retirada continua a ser feita pelo administrador) e tickets de recolha de bicicletas não devolvidas.

## Regras de negócio

| ID | Regra | Parâmetros e limites |
| :--- | :--- | :--- |
| **BR-MAN-12** | Só o **operador responsável** fecha o ticket, e só enquanto está `EM_CURSO`. | Outro operador, ticket `ABERTO` ou já `CONCLUIDO` dá 409. Ticket inexistente dá 404. Sem token dá 401; `ADMIN` ou `COURIER` dá 403. |
| **BR-MAN-13** | Fechar exige **notas da reparação**. O ticket passa a `CONCLUIDO` e o SLA fica `CUMPRIDO` ou `INCUMPRIDO` (BR-MAN-05). | Notas com **1 a 1000 caracteres**; vazias ou com 1001 dão 400. |
| **BR-MAN-14** | Ao fechar, a bicicleta **volta ao serviço**: deixa de estar impedida e fica `DISPONIVEL` num hub (ver tabela abaixo). | A bateria não é verificada: abaixo de 75% fica no hub, mas não é elegível. |
| **BR-MAN-15** | Se a bicicleta tiver **outro ticket `AVARIA` ou `ACIDENTE` por concluir**, o ticket fecha, mas a bicicleta fica como está. | `REVISAO_PREVENTIVA` não impede a bicicleta. |
| **BR-MAN-16** | Quando a bicicleta está fora de um hub, o operador **indica o hub** onde a deixa. Se o hub não servir, **nada muda**. | Hub em falta dá 400. Hub inexistente dá 404. Hub inativo ou cheio dá 409. |
| **BR-MAN-17** | Dois pedidos ao mesmo tempo são tratados um a um (`FOR UPDATE`). | Dois fechos do mesmo ticket: um dá 200 e o outro 409. |

### O que acontece à bicicleta (BR-MAN-14)

| A bicicleta está... | Depois de fechar o ticket |
| :--- | :--- |
| `DISPONIVEL` num hub | Fica no mesmo hub, sem impedimento. |
| `MANUTENCAO` (fora de um hub) | Fica `DISPONIVEL` no hub indicado. |
| `SUSPEITA_AVARIA` (reportada por um estafeta) | O operador recolheu-a e reparou-a: fica `DISPONIVEL` no hub indicado. |

## API

| Método | Rota | Acesso | Corpo | Respostas |
| :--- | :--- | :---: | :--- | :--- |
| PATCH | `/api/tickets/{id}/close` | `OPERATOR` | `notes`, `hubIdentifier` (só se a bicicleta estiver fora de um hub) | 200, 400, 401, 403, 404, 409 |

Os tickets passam a mostrar as notas da reparação (`resolutionNotes`).

## Interface

* `operator-tickets.html`: na vista "Os meus em curso", o botão **Fechar ticket** abre um formulário com as notas e, se a bicicleta estiver fora de um hub e não tiver outra avaria ou acidente por concluir, a escolha do hub (sem nenhum pré-selecionado). A página é só para o `OPERATOR`; os outros perfis são redirecionados.
* `admin-tickets.html`: mostra as notas da reparação dos tickets concluídos.

## Testes

| Tipo | Ficheiros |
| :--- | :--- |
| Unitários | `TicketTest`, `TicketServiceTest`, `BicycleMaintenanceTest` |
| Camada web | `TicketControllerTest` |
| Concorrência (PostgreSQL) | `TicketConcurrencyIT` |
| Browser (Playwright) | `TicketWebIT` |
| Aceitação (Cucumber) | `fecho_de_tickets.feature`, `TicketSteps` |
