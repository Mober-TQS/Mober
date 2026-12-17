# Simulador de Telemetria da Frota — Möber

Serviço de simulação da frota de bicicletas elétricas para o projeto **Möber**, baseado no simulador de telemetria sobre MQTT.

---

## 1. Como Correr

O simulador e o broker MQTT correm através do Docker Compose:

```bash
# Iniciar o broker e o simulador em segundo plano
docker compose up -d

# Ver os logs do simulador
docker compose logs -f simulator

# Parar os serviços
docker compose down
```

* **Broker MQTT:** Acessível em `localhost:1883` (sem autenticação).
* **Cenário carregado:** `scenarios/mober.yml` (configurado por omissão em `application.properties`).

---

## 2. Cenário Möber (`mober.yml`)

O cenário modela a operação em **Aveiro**, com:
* **Identificador da frota:** `mober-fleet-01`.
* **6 Hubs estratégicos:** Glicínias Plaza, Fórum Aveiro, Estação, Universidade de Aveiro, Hospital e Cais da Fonte Nova.
* **20 Bicicletas Elétricas (`mober-bike-0001` a `mober-bike-0020`):**
  * Níveis de bateria para validar as regras de negócio: 75 % ou mais para reservar ou levantar, aviso a 15 %, corte do motor a 5 % e troca de bateria abaixo de 20 %.
  * A andar, a bateria gasta 2 %/min. Parada num hub, carrega 0,2 %/min, mas só se estiver em serviço (`DISPONIVEL` ou `RESERVADA`) e sem impedimento por avaria.
* O cenário normal não gera avarias aleatórias nem programadas. Para demonstrar os tickets, arranca o cenário de demonstração com o comando abaixo na raiz do repositório. As duas avarias repetem-se a cada arranque deste cenário.
  * `mober-bike-0004`: desgaste de travões (`BRAKE_WEAR`) aos 40 s; a avaria desaparece aos 160 s, mas o ticket fica.
  * `mober-bike-0016`: sobreaquecimento (`BATTERY_OVERHEAT`) aos 80 s, até o ticket ser fechado.

    SIMULATOR_SCENARIO_FILE=classpath:scenarios/mober-demo.yml docker compose up -d --build simulator

Para regressar ao cenário normal, executa o mesmo comando sem definir a variável de ambiente.

A troca manual envia o comando MQTT set_battery com a percentagem e a versão da bateria. Cada leitura posterior confirma a versão aplicada. Se o simulador reiniciar, o backend repõe a última carga conhecida da bateria substituída.

O que o backend faz com a telemetria e com as avarias está em [scrum-300.md](scrum-300.md).

---

## 3. Tópicos MQTT e Formato de Mensagens

Todas as mensagens seguem a especificação JSON Schema v1.1.0 ([contrato](../simulator/contract/README.md)).

### 3.1. Telemetria periódica
* **Tópico:** `fleet/mober-fleet-01/vehicles/{vehicleId}/telemetry`
* **Frequência:** A cada 10 segundos por veículo (com flag *retained* ativa).
* **Exemplo de Payload:**
```json
{
  "schemaVersion": "1.1.0",
  "messageId": "7d9f2c4e-3b1a-4e55-9a60-0c1f8f6b1a01",
  "type": "telemetry",
  "timestamp": "2026-11-27T17:35:10Z",
  "fleetId": "mober-fleet-01",
  "vehicleId": "mober-bike-0001",
  "data": {
    "batteryPercent": 95.0,
    "lockState": "locked",
    "position": { "lat": 40.6272, "lon": -8.6471 },
    "hubId": "hub-glicinias",
    "faultCode": null,
    "speedKmh": 0.0,
    "chargingEnabled": true
  }
}
```

### 3.2. Eventos e Avarias
* **Tópico:** `fleet/mober-fleet-01/vehicles/{vehicleId}/events`
* **Emitido:** Apenas quando ocorre uma alteração de estado (ex: `FAULT_RAISED`, `FAULT_CLEARED`, `LOCK_CHANGED`).
* **Exemplo de Payload:**
```json
{
  "schemaVersion": "1.1.0",
  "messageId": "a1b2c3d4-e5f6-7a8b-9c0d-1e2f3a4b5c6d",
  "type": "event",
  "timestamp": "2026-11-27T17:35:40Z",
  "fleetId": "mober-fleet-01",
  "vehicleId": "mober-bike-0004",
  "data": {
    "eventType": "FAULT_RAISED",
    "severity": "WARNING",
    "faultCode": "BRAKE_WEAR",
    "lockState": null,
    "description": "Brake wear detected on vehicle mober-bike-0004"
  }
}
```

### 3.3. Comandos e Respostas
* **Tópicos para enviar comandos:** `fleet/mober-fleet-01/vehicles/{vehicleId}/commands/{unlock|lock|ping|park|charge_on|charge_off|clear_fault|set_battery}`
* **Tópico de resposta:** `fleet/mober-fleet-01/vehicles/{vehicleId}/responses`
* **Comportamento:**
  * `unlock`: Destranca a bicicleta e inicia viagem para outro hub (rejeitado se tiver avaria ativa). Ao chegar, segue para outro hub, até receber `park`. Se a bicicleta estiver em pausa a meio de uma viagem, retoma a viagem onde parou e publica `LOCK_CHANGED` (`unlocked`); só uma avaria crítica o impede.
  * `lock`: Tranca a bicicleta no hub. A meio de uma viagem, faz um bloqueio temporário (US-EST-04): a bicicleta fica parada no sítio, com `lockState: locked`, mantém a viagem e publica `LOCK_CHANGED` (`locked`).
  * `ping`: Verifica a conectividade do veículo (responde `COMPLETED`).
  * `park`: Tranca a bicicleta no hub indicado em `hubId`, esteja onde estiver. Para um hub que o cenário não conhece, é preciso indicar também a `position`.
  * `charge_on` e `charge_off`: Ligam e desligam o carregamento no hub. Uma avaria desliga a carga de imediato e impede a reativação até ser eliminada.
  * `clear_fault`: Exige o UUID da avaria ativa. Em caso de correspondência, publica `FAULT_CLEARED`.
* Fora de uma viagem, o backend corrige a bicicleta a cada leitura: um comando enviado à mão que contrarie a base de dados é desfeito em cerca de 10 segundos.

---

## 4. Testes e Validação Rápida

Com os contentores a correr, pode validar-se o funcionamento com o cliente `mosquitto`:

```bash
# 1. Ouvir a telemetria de todas as bicicletas
docker compose exec broker mosquitto_sub -v -t 'fleet/mober-fleet-01/vehicles/+/telemetry'

# 2. Ouvir apenas avarias e eventos
docker compose exec broker mosquitto_sub -v -t 'fleet/mober-fleet-01/vehicles/+/events'

# 3. Enviar comando de desbloqueio (unlock) à mober-bike-0001
docker compose exec broker mosquitto_pub -t 'fleet/mober-fleet-01/vehicles/mober-bike-0001/commands/unlock' -m '{
  "schemaVersion": "1.1.0",
  "messageId": "c3a1f8d0-6a24-4f67-b1d2-9e3e4a5b6c03",
  "type": "command",
  "timestamp": "2026-11-27T18:00:00Z",
  "fleetId": "mober-fleet-01",
  "vehicleId": "mober-bike-0001",
  "data": {
    "commandId": "e5b2a9c1-0d3f-4a8e-8b77-1c2d3e4f5a04"
  }
}'
```
