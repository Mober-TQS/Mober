# SCRUM-53: Movimentação de bicicletas entre hubs e atualização de bateria (US-OP-03)

> **Épico:** 2 — Gestão de Hubs e Inventário de Frota.
> **História:** como operador de terreno, quero registar a movimentação de bicicletas entre hubs e atualizações de bateria após troca no local, para manter a rede equilibrada antes das horas de ponta.

Continua o inventário de [SCRUM-52](scrum-52.md): reutiliza o `FleetService`, o bloqueio pessimista e a regra de elegibilidade (BR-INV-08).

## Como os critérios de aceitação se traduzem

| Critério de aceitação | Como é cumprido |
| :--- | :--- |
| Permite atualizar o hub associado a uma bicicleta durante o rebalanceamento | `PATCH /api/bicycles/{fleetId}/hub` (BR-INV-11) |
| Reflete imediatamente a nova disponibilidade nos hubs | A ocupação e as bicicletas elegíveis de cada hub são calculadas a cada leitura, na mesma base de dados e depois do commit do movimento: não há contadores a sincronizar |

## Regras de negócio

| ID | Regra | Parâmetros e limites |
| :--- | :--- | :--- |
| **BR-INV-11** | Mover uma bicicleta: tem de estar `DISPONIVEL`, sem impedimento por avaria e no hub de origem indicado no pedido. O destino tem de ser outro hub, existente, ativo e com vaga. O estado mantém-se `DISPONIVEL`. A origem não é validada nem bloqueada, por isso é possível retirar bicicletas de um hub inativo. | Destino igual à origem dá 400. Bicicleta ou destino inexistente dá 404. Bicicleta não `DISPONIVEL`, fora do hub de origem ou com avaria dá 409. Destino inativo ou cheio dá 409 e a bicicleta fica onde estava. |
| **BR-INV-12** | Registar a bateria após uma troca no local: só para bicicletas `DISPONIVEL`. Valor inteiro de 0 a 100. Guarda-se também a hora do registo. A elegibilidade é recalculada de imediato. Uma bicicleta com avaria pode ter a bateria registada, mas continua sem ser elegível. | **-1 e 101 recusados, 0 e 100 aceites**, 80,5 recusado, valor em falta ou não numérico dá 400. Bicicleta inexistente dá 404. Bicicleta não `DISPONIVEL` dá 409. |
| **BR-INV-13** | Operador e administrador podem mover bicicletas e registar a bateria. Mudar o estado continua a ser só do administrador. | Sem token dá 401; estafeta dá 403. |

### Porque se indica o hub de origem

O pedido leva `fromHubIdentifier`. Sem ele, o servidor aceitaria mover uma bicicleta que o operador julga estar noutro hub (identificador mal escrito, ecrã desatualizado) e dois operadores a moverem a mesma bicicleta ao mesmo tempo ficariam ambos "bem sucedidos". Com ele, o segundo pedido recebe 409 (`LocationMismatch`) em vez de sobrepor silenciosamente o primeiro.

### Porque só `DISPONIVEL`

Uma bicicleta `RESERVADA` já foi prometida a um estafeta no hub onde está; `EM_USO` não está em nenhum hub; `MANUTENCAO` e `RETIRADA` não ocupam vaga. Trocar a bateria de uma bicicleta em outro estado fica para os fluxos respetivos (telemetria, manutenção).

## API

Todas as rotas exigem token Bearer. Escrita de localização e bateria para `OPERATOR` e `ADMIN`.

| Método | Rota | Corpo | Respostas |
| :--- | :--- | :--- | :--- |
| PATCH | `/api/bicycles/{fleetId}/hub` | `fromHubIdentifier`, `toHubIdentifier` | 200 com a bicicleta, 400, 404, 409 |
| PATCH | `/api/bicycles/{fleetId}/battery` | `batteryPercent` (inteiro, 0 a 100) | 200 com a bicicleta (incluindo `eligibleForBooking`), 400, 404, 409 |
| GET | `/api/hubs`, `/api/hubs/{identifier}` | — | Passa a incluir `eligibleBicycles` |

## Implementação

- **`FleetService.moveBicycle`** verifica por esta ordem: destino ≠ origem (sem tocar na base de dados), bicicleta (bloqueada), estado, localização, avaria, e finalmente `placeInHub` (bloqueia o destino, verifica ativo e vaga). Duas exceções novas: `NotAvailable` e `LocationMismatch` (ambas 409).
- **Sem bloqueio na origem**: libertar uma vaga não precisa de bloqueio, e assim dois movimentos cruzados (A→B e B→A) nunca ficam um à espera do outro. A ordem de bloqueio continua a ser bicicleta, depois hub.
- **`FleetService.recordBattery`** bloqueia a bicicleta. É obrigatório: o Hibernate grava a linha inteira, e sem bloqueio uma troca de bateria simultânea podia reverter uma retirada.
- **`batteryUpdatedAt`**: instante do último registo, a partir de um `Clock` injetado (testável sem relógio real). A telemetria futura deverá comparar esta hora com a da leitura para decidir qual vale.
- **`eligibleBicycles`** no hub conta as bicicletas elegíveis com `Bicycle.isEligibleForBooking`, para a regra de elegibilidade existir num só sítio. A ocupação continua a ser `countByCurrentHub`.
- **Segurança**: um matcher novo em `SecurityConfig` abre só estas duas rotas ao operador; todas as outras escritas continuam a ser só do administrador.

## Testes

Segue a mesma divisão da [SCRUM-52](scrum-52.md#testes): cada regra é testada na camada mais estreita que a consegue verificar, e os limites já cobertos (por exemplo 74 % e 75 % da elegibilidade) não são repetidos. Os testes foram escritos antes do código de cada passo.

| Tipo | Ficheiros | Base de dados | O que cobre |
| :--- | :--- | :--- | :--- |
| Unitários (Mockito) | `FleetServiceTest` | — | BR-INV-11: sucesso, mesmo hub, bicicleta e destino desconhecidos, os 5 estados que não são `DISPONIVEL`, origem errada, avaria, destino cheio ou inativo (a bicicleta fica onde estava) e sair de um hub inativo. BR-INV-12: valor e hora gravados com um `Clock` fixo, os 5 estados que não são `DISPONIVEL`, bicicleta desconhecida e avaria. `eligibleBicycles` com uma bicicleta elegível, uma com bateria baixa e uma com bateria desconhecida |
| Camada web (`@WebMvcTest`) | `FleetControllersTest` | — | Argumentos que chegam ao serviço, 400 sem chegar ao serviço (origem ou destino em falta ou com `/`; bateria -1, 101, **80,5**, em falta, nula ou não numérica), 0 e 100 aceites, as duas exceções novas traduzidas para 409, operador e administrador 200, estafeta 403 e sem sessão 401 |
| Concorrência | `FleetConcurrencyIT` | PostgreSQL | 4 corridas repetidas 10 vezes (ver abaixo) |
| Aceitação (BDD) | `rebalanceamento.feature`, `FleetSteps` | PostgreSQL | 7 cenários `@REQ_SCRUM-53` pela API real: os dois critérios de aceitação, hub cheio, bicicleta reservada, origem errada, bateria que torna a bicicleta elegível, bicicleta em manutenção e estafeta |

O teste do 80,5 apanhou um defeito real: com `Integer`, o Jackson aceita `80.5` e grava `80`. O campo é por isso um `BigDecimal` com `@Digits(integer = 3, fraction = 0)`. O mesmo acontece com a capacidade de um hub (`HubController`), que não faz parte desta issue e fica por corrigir.

### Corridas e o que as faz falhar

Cada teste foi confirmado à mão: com a alteração indicada, falha em todas as repetições (ou quase), e com o código real passa sempre.

| Corrida | Resultado esperado | Falha quando... |
| :--- | :--- | :--- |
| Duas bicicletas diferentes movidas para a última vaga do mesmo hub | Só uma entra; a outra recebe `HubFull` e fica na origem | o hub de destino não é bloqueado (10/10) |
| A mesma bicicleta movida de A para B e de A para C | Só uma é aceite; a outra recebe `LocationMismatch`; ocupação total 1 | a bicicleta não é bloqueada ao mover (10/10) |
| Registo de bateria em simultâneo com uma retirada | A bicicleta acaba `RETIRADA` e fora de qualquer hub | a bicicleta não é bloqueada ao registar a bateria (10/10) |
| A→B e B→A ao mesmo tempo, com vaga | Os dois são aceites, sem impasse | a origem também é bloqueada (9/10) |

## Fora do âmbito

- Passar as mudanças de estado (manutenção, reparação) do administrador para o operador: pertence à US-OP-02.
- Histórico de movimentações, mover várias bicicletas num pedido e um estado "em transporte".
- Ingestão de telemetria: o `hubId` do simulador nunca deve alterar o hub de uma bicicleta.
