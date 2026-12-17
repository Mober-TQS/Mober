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

A devolução fecha a viagem e marca o estacionamento como pendente na mesma transação. Após o commit, o backend envia `park` com o hub e a versão do movimento. Enquanto não receber `COMPLETED` para o mesmo hub e versão, a bicicleta ocupa a vaga mas não aceita reservas nem levantamentos. Uma nova leitura repete o comando mesmo quando já indica o hub correto.

Os comandos `park` e `unlock` de levantamento levam `movementVersion`. A versão cresce por bicicleta na base de dados. O simulador memoriza a última versão aplicada por bicicleta durante a execução e rejeita mensagens mais antigas com `STALE_MOVEMENT`. Uma nova execução do simulador perde essa memória.

Quando surge uma avaria, o simulador desliga imediatamente a carga e rejeita novas ordens de carregamento. O backend também envia a ordem de desligar a carga após confirmar a transação de bloqueio.

Ao fechar o último ticket bloqueante, o backend pede a limpeza da ocorrência após o commit. A reparação está pendente enquanto o ticket estiver fechado e a última avaria continuar registada. A bicicleta não aceita reservas, levantamentos nem carregamento até receber uma resposta positiva para essa ocorrência ou uma leitura posterior sem avaria. Se a resposta se perder, a reconciliação volta a tentar. Uma avaria sem UUID requer uma leitura sem avaria.

A cada leitura aceite, `VehicleSync` compara o que a bicicleta diz com a base de dados e envia só o que falta. Uma mensagem perdida ou um reinício do simulador corrigem-se na leitura seguinte (cerca de 10 s).

| Estado na base de dados | A bicicleta diz que | Comando |
| :--- | :--- | :--- |
| `DISPONIVEL` ou `RESERVADA`, no hub H | aguarda estacionamento, está destrancada ou noutro sítio | `park` em H |
| `DISPONIVEL` ou `RESERVADA`, sem impedimento nem reparação pendente | não carrega | `charge_on` |
| `DISPONIVEL`, com impedimento por avaria | carrega | `charge_off` |
| `SUSPEITA_AVARIA`, `MANUTENCAO` ou `RETIRADA` | está destrancada | `lock` |
| `SUSPEITA_AVARIA`, `MANUTENCAO` ou `RETIRADA` | carrega | `charge_off` |
| Em serviço ou em viagem, com a avaria tratada e sem impedimento | tem a avaria | `clear_fault` |
| Com um levantamento pendente | qualquer coisa | nenhum |

A sincronização usa quatro threads por omissão (mober.vehicle-sync.workers). Os envios MQTT decorrem fora das transações. Cada bicicleta executa uma tarefa de cada vez e só conserva a última tarefa pendente de cada tipo (leitura, avaria, devolução e troca de bateria). Após cada tarefa, a bicicleta volta ao fim da fila se ainda houver trabalho. O prazo de cada comando é configurável em mober.mqtt.command-timeout (10 s por omissão). A leitura seguinte permite repetir ordens sem confirmação.

## Como chegam as avarias

O evento `FAULT_RAISED` dá a notícia e a gravidade. Se ele se perder, o `faultCode` da telemetria seguinte dá a mesma avaria. O simulador gera um UUID `faultId` por ocorrência, partilhado pelo evento e pelas leituras. O backend guarda as ocorrências em `fault_occurrence`. O comando `clear_fault` inclui o mesmo UUID. O simulador rejeita uma tentativa de limpar outra ocorrência com `STALE_FAULT`. É necessário atualizar os dois serviços em conjunto para permitir a limpeza de avarias.

O fecho inclui `descriptionVersion` (por omissão 0). Cada avaria acrescentada ou recorrente incrementa a versão. Um pedido desatualizado devolve 409 e obriga a rever o ticket. A procura de espaço percorre todos os tickets de avaria por concluir.

Durante um levantamento, as avarias ficam guardadas e são processadas na transação que liberta a bicicleta. Quando muda o estafeta durante a aquisição dos bloqueios, a leitura seguinte recupera as ocorrências pendentes. A ordem dos bloqueios é a da reserva e do levantamento: estafeta, bicicleta, hub.

## Contrato, dados e configuração

| Onde | Alteração |
| :--- | :--- |
| Contrato do simulador | Versão **1.1.0**, só com acrescentos: ver o [changelog](../simulator/contract/CHANGELOG.md). |
| `bicycle` | Colunas opcionais `reported_fault`, `reported_fault_id` e `reported_fault_at`, criadas no arranque. |
| `reservation` | Novo estado `CANCELADA`; a restrição `CHECK` é atualizada no arranque. |
| `mober.telemetry.mqtt.events-topic` | Nova, com o valor `fleet/+/vehicles/+/events` por omissão. |
| `scenarios/mober.yml` | Sem avarias automáticas. As duas programadas estão em mober-demo.yml. |

## Testes

| Tipo | Ficheiros |
| :--- | :--- |
| Simulador | `SimulationEngineTest`, `CommandServiceTest`, `CommandMessageMapperTest` e os exemplos do contrato |
| Unitários | `VehicleOrderTest`, `VehicleSyncTest`, `TelemetryMessageParserTest`, `MqttTelemetryAdapterTest`, `BicycleMaintenanceTest` |
| Serviço (H2) | `TelemetryFaultServiceTest` |
| Integração | `MqttUnlockAdapterIT` (simulador real), `MqttTelemetryIT` (broker real), `TelemetryFaultConcurrencyIT` e `ReservationStatusConstraintIT` (PostgreSQL) |
| Aceitação (Cucumber) | `avarias_da_telemetria.feature`, `TelemetryFaultSteps` |

## Trocas de bateria

Cada troca incrementa a versão da bateria na base de dados. Após o commit, o backend envia set_battery. Enquanto a telemetria indicar uma versão anterior, a carga registada fica protegida e o comando é repetido. A posição, o cadeado e as avarias continuam a ser processados. A mesma versão nunca repõe carga já gasta.
