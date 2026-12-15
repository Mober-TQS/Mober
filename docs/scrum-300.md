# SCRUM-300: Ajustar o simulador e a telemetria à Möber

> O simulador passa a seguir o que acontece na Möber (devoluções, carregamento, reparações) e o backend passa a tratar as avarias que as bicicletas comunicam.

Antes desta história, a bateria só subia, a viagem do simulador parava no primeiro hub (e com ela a distância e o custo) e as avarias eram ignoradas.

Fora do âmbito: mostrar no mapa a bicicleta a mover-se e avisar o estafeta de que a viagem ou a reserva acabou por avaria.

## Regras de negócio

| ID | Regra |
| :--- | :--- |
| **BR-TEL-01** | A viagem do simulador avança aos poucos, de hub em hub, até à devolução. A bicicleta gasta 2 %/min a andar. |
| **BR-TEL-02** | A devolução é aceite em qualquer altura. O estafeta paga os quilómetros medidos até aí e a bicicleta fica no hub escolhido. O salto até lá não é cobrado. |
| **BR-TEL-03** | Só carregam as bicicletas paradas num hub e em serviço (`DISPONIVEL` ou `RESERVADA`) sem impedimento por avaria, a 0,2 %/min. |
| **BR-TEL-04** | Uma avaria nova impede reservas e abre um ticket `AVARIA` com origem `TELEMETRIA`. Se já houver um ticket `AVARIA` por concluir, a avaria é acrescentada à descrição dele; só se abre outro se não couber. |
| **BR-TEL-05** | Uma avaria **crítica** (`BATTERY_OVERHEAT`) termina a viagem sem custo: liberta a caução, devolve a taxa de reserva e a bicicleta fica `SUSPEITA_AVARIA`. |
| **BR-TEL-06** | Um **aviso** (`BRAKE_WEAR`, `FLAT_TIRE` ou um código desconhecido) deixa a viagem acabar normalmente. |
| **BR-TEL-07** | A avaria de uma bicicleta reservada passa a reserva a `CANCELADA`, liberta a caução e devolve a taxa. Se o prazo já tiver passado, a reserva só expira, sem devolução da taxa. |
| **BR-TEL-08** | Só o operador dá a avaria por resolvida, ao fechar o ticket. O fim da avaria na telemetria não fecha o ticket. |
| **BR-TEL-09** | Em `SUSPEITA_AVARIA` e `MANUTENCAO`, a avaria também impede a bicicleta e vai para um ticket: só volta ao serviço depois de ele ser fechado. Numa bicicleta `RETIRADA` fica só no log. |

O reporte de avaria feito pelo estafeta (US-EST-08) passa a ter o mesmo acerto da BR-TEL-05.

## Como o simulador é mantido alinhado

A cada leitura aceite, `VehicleSync` compara o que a bicicleta diz com a base de dados e envia só o que falta. Uma mensagem perdida ou um reinício do simulador corrigem-se na leitura seguinte (cerca de 10 s).

| Estado na base de dados | A bicicleta diz que | Comando |
| :--- | :--- | :--- |
| `DISPONIVEL` ou `RESERVADA`, no hub H | está destrancada ou noutro sítio | `park` em H |
| `DISPONIVEL` ou `RESERVADA`, sem impedimento | não carrega | `charge_on` |
| `DISPONIVEL`, com impedimento por avaria | carrega | `charge_off` |
| `SUSPEITA_AVARIA`, `MANUTENCAO` ou `RETIRADA` | está destrancada | `lock` |
| `SUSPEITA_AVARIA`, `MANUTENCAO` ou `RETIRADA` | carrega | `charge_off` |
| Em serviço ou em viagem, com a avaria tratada e sem impedimento | tem a avaria | `clear_fault` |
| Com um levantamento pendente | qualquer coisa | nenhum |

Os envios correm numa thread própria e fora de transações: um broker em baixo não atrasa a telemetria, as devoluções nem os pagamentos.

## Como chegam as avarias

O evento `FAULT_RAISED` dá a notícia e a gravidade. Se ele se perder, o `faultCode` da telemetria seguinte dá a mesma avaria. A bicicleta guarda o último código tratado, por isso as repetições não fazem nada.

Uma avaria que chegue durante um levantamento pendente, ou no instante em que a bicicleta muda de mãos, é tratada na leitura seguinte. A ordem dos bloqueios é a da reserva e do levantamento: estafeta, bicicleta, hub.

## Contrato, dados e configuração

| Onde | Alteração |
| :--- | :--- |
| Contrato do simulador | Versão **1.1.0**, só com acrescentos: ver o [changelog](../simulator/contract/CHANGELOG.md). |
| `bicycle` | Colunas opcionais `reported_fault` e `reported_fault_at`, criadas no arranque. |
| `reservation` | Novo estado `CANCELADA`; a restrição `CHECK` é atualizada no arranque. |
| `mober.telemetry.mqtt.events-topic` | Nova, com o valor `fleet/+/vehicles/+/events` por omissão. |
| `scenarios/mober.yml` | Novos ritmos da bateria e sem avarias aleatórias. Ficam as duas programadas. |

## Testes

| Tipo | Ficheiros |
| :--- | :--- |
| Simulador | `SimulationEngineTest`, `CommandServiceTest`, `CommandMessageMapperTest` e os exemplos do contrato |
| Unitários | `VehicleOrderTest`, `VehicleSyncTest`, `TelemetryMessageParserTest`, `MqttTelemetryAdapterTest`, `BicycleMaintenanceTest` |
| Serviço (H2) | `TelemetryFaultServiceTest` |
| Integração | `MqttUnlockAdapterIT` (simulador real), `MqttTelemetryIT` (broker real), `TelemetryFaultConcurrencyIT` e `ReservationStatusConstraintIT` (PostgreSQL) |
| Aceitação (Cucumber) | `avarias_da_telemetria.feature`, `TelemetryFaultSteps` |

## Limites conhecidos

* Entre a devolução e a leitura seguinte, o simulador ainda mostra a bicicleta em andamento. Um levantamento nesse intervalo é aceite e a viagem nova começa onde o simulador estiver, não no hub. Só são cobrados os quilómetros andados depois do levantamento.
* Se um levantamento começar no instante exato em que um `park` está a ser enviado, a bicicleta pode ficar trancada no início da viagem. O estafeta resolve-o com o desbloqueio normal.
* A carga registada pelo operador depois de uma troca de bateria é substituída pela leitura seguinte do simulador, que não sabe da troca. Já acontecia antes.
* Entre o fecho do ticket e o `clear_fault` (cerca de 10 s), a bicicleta já aparece como elegível, mas o simulador recusa o desbloqueio. O levantamento falha e pode ser repetido.
* As avarias programadas repetem-se a cada arranque do simulador.
