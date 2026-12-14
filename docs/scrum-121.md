# SCRUM-121: Configurar a caução e o preço por quilómetro (US-ADM-04)

> **Épico:** 6 — Faturação Dinâmica e Pagamentos por Quilómetro.
> **História:** como administrador da Mober, quero configurar os valores de caução e o preço por quilómetro, para manter o modelo comercial da empresa atualizado.

Fora do âmbito: configurar a taxa de reserva (5 €) e a sobretaxa de atraso (2 €/h), o fluxo de troca de bicicleta e a atualização periódica do preço no mapa.

## Regras de negócio

| ID | Regra | Parâmetros e limites |
| :--- | :--- | :--- |
| **BR-ADM04-01** | A caução e o preço são obrigatórios e superiores a 0, com até 8 dígitos inteiros. Casas decimais a mais são recusadas, mesmo que sejam zeros. Só o custo é arredondado, ao cêntimo (`HALF_UP`). | Caução até **2** casas (mínimo 0,01); preço até **3** (mínimo 0,001). Uma caução `1.000` dá 400. |
| **BR-ADM04-02** | Valem os valores iniciais até haver uma alteração; depois vale a última, também após reiniciar. | 10,00 € e 0,07 €/km (`mober.pickup.deposit-amount`, `mober.pricing.price-per-km`). Um valor inicial inválido impede o arranque. |
| **BR-ADM04-03** | O que o estafeta aceita não muda. Com reserva, os valores ficam fixos ao reservar e valem enquanto ela estiver ativa. Sem reserva, ficam fixos no pedido de levantamento. | Se a reserva expirar, deixam de valer. |
| **BR-ADM04-04** | Só o `ADMIN` altera; qualquer conta autenticada consulta. | Sem token dá 401; `COURIER` ou `OPERATOR` a alterar dá 403. |
| **BR-ADM04-05** | Cada alteração guarda quem a fez e quando. | A tabela `pricing_change` só recebe inserções; vale o maior `id`. |
| **BR-ADM04-06** | Reservar, ou levantar sem reserva, com valores diferentes dos atuais é recusado, sem cobrança, sem caução e sem prender a bicicleta. Repetir um pedido já aceite nunca é recusado por causa do preço. | 409 com `code: PRICE_CHANGED`. A comparação é por valor (`0.07` e `0.070` são iguais). |

## API

| Método | Rota | Alteração | Respostas |
| :--- | :--- | :--- | :--- |
| GET | `/api/pricing` | Nova: `depositAmount` e `pricePerKm`. | 200, 401 |
| PUT | `/api/pricing` | Nova: os mesmos campos, como número ou texto. | 200, 400, 401, 403 |
| POST | `/api/reservations` | Campos opcionais `expectedPricePerKm` e `expectedDepositAmount`. | Também 409 `PRICE_CHANGED` |
| POST | `/api/rides/pickups` | Os mesmos campos opcionais, que só contam sem reserva. | Também 409 `PRICE_CHANGED` |

A resposta da reserva (e `GET /api/reservations/me/active`) passa a ter `pricePerKm` e `depositAmount`; `GET /api/rides/me/active` passa a ter `pricePerKm`. Quem não envia os campos `expected*` não confirma nada; o mapa envia-os sempre. A API responde sempre com a caução a 2 casas e o preço a 3 (um `1e2` aceite é devolvido como `100.00`).

## Dados e migração

| Tabela | Alteração |
| :--- | :--- |
| `pricing_change` | Nova: `deposit_amount numeric(10,2)`, `price_per_km numeric(11,3)`, `changed_by` (sem chave estrangeira), `changed_at`. |
| `reservation` | `price_per_km numeric(11,3)`. A caução aceite é o montante da autorização guardada em `deposit_authorization`, pela chave da reserva. |
| `pickup_attempt` | `price_per_km numeric(11,3)` e `deposit_amount numeric(10,2)`. |
| `usage` | `price_per_km` passa de `numeric(10,2)` para `numeric(11,3)`. |

Nas bases PostgreSQL existentes, `db/pickup-schema-upgrade.sql` cria as colunas novas (as linhas antigas ficam com 0,07 e 10,00), alarga `usage.price_per_km` e preenche com 0,07 as viagens sem preço. Copia também da reserva ativa (mesmo utilizador e bicicleta) a chave e o montante da caução e o preço para as tentativas de levantamento que o código anterior deixou em `PREPARADA`, para não ser autorizada uma segunda caução.

## Interface

* `admin-pricing.html` (entrada **Tarifas**, só `ADMIN`): mostra os valores em vigor e altera-os. Aceita vírgula ou ponto e envia o que foi escrito como texto; os limites são validados pelo servidor.
* `map.html`: mostra o preço e a caução em vigor antes de aceitar, os da reserva enquanto está ativa e os da viagem durante a viagem. Sem valores conhecidos, não deixa reservar nem levantar sem reserva, e distingue «a obter» de «não foi possível obter». O levantamento pendente guardado no navegador é repetido com os valores aceites.

## Testes

| Tipo | Ficheiros |
| :--- | :--- |
| Unitários | `PricingTest`, `PricingServiceTest` |
| Persistência | `PricingHistoryTest`, `PickupSchemaUpgradeIT` (PostgreSQL) |
| Camada web | `PricingControllerTest`, `ReservationControllerTest` |
| Serviço e API | `ReservationServiceTest`, `PickupPreparationTest`, `PickupPricingApiTest` |
| Aceitação (Cucumber) | `precos.feature`, `PricingSteps` |
| Frontend (jsdom) | `map.test.js`, `admin-pricing.test.js` |
| Browser (Playwright) | `PricingWebIT`: o administrador altera as tarifas e o estafeta vê-as e reserva com elas; inclui a acessibilidade da página das tarifas |

O `PricingWebIT` corre com `./mvnw clean verify -Pe2e` e está associado a esta história em `scripts/xray-e2e.py`.

## Desvios ao plano e limites conhecidos

* Não foi criada a coluna `reservation.deposit_amount`: o valor aceite já fica na autorização da caução.
* Uma reserva feita antes da SCRUM-112 não tem caução autorizada: o levantamento autoriza a que estiver em vigor. Só pode acontecer nos 30 minutos após a instalação.
* O preço só está limitado a 8 dígitos inteiros: um preço absurdamente alto pode fazer o total da viagem exceder o `numeric(10,2)` onde é guardado.
* No primeiro arranque sobre uma base antiga, o Hibernate regista 3 `ALTER ... NOT NULL` falhados (as colunas novas de `reservation` e `pickup_attempt`); o script de atualização cria-as logo a seguir.
