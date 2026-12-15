# SCRUM-122: Painel global de frota e saúde da plataforma (US-ADM-05)
> **História:** como administrador da Mober, quero monitorizar num painel global a disponibilidade da frota e a saúde técnica da plataforma, para detetar falhas de sistema ou de telemetria rapidamente.

**Critério de aceitação:** o painel apresenta contagens globais de veículos por estado, o estado dos serviços/telemetria e a taxa de resolução de tickets.

O painel só lê dados. Junta informação dos módulos `fleet`, `maintenance` e `telemetry`, cada um através de um método público próprio, sem expor as entidades.

## Decisões da equipa

| # | Pergunta | Decisão | Alternativas rejeitadas |
| :--- | :--- | :--- | :--- |
| **D1** | Quando é que a telemetria de uma bicicleta conta como em falha? | Sem leituras há **mais de 60 s**, configurável em `mober.telemetry.stale-after` (valor inicial `60s`). O simulador emite uma leitura a cada 10 s, por isso são 6 leituras seguidas perdidas. | 30 s (falsos alarmes com o QoS `AT_MOST_ONCE`); 5 min (deteção demasiado lenta). |
| **D2** | Como se calcula a taxa de resolução de tickets? | **`CONCLUIDO / total` desde sempre**, com o número absoluto ao lado (ex.: `42/50 (84 %)`). | Janela temporal (últimos N dias); taxa de cumprimento do SLA (fica para a US-ADM-02). |
| **D3** | Que serviços aparecem no estado da plataforma? | **Broker MQTT e frescura da telemetria.** | Base de dados (com a base de dados em baixo, o login e o próprio pedido do painel falham antes de chegar a resposta, por isso apareceria sempre `UP`; a página mostra um erro quando não consegue obter dados); latência e taxa de erro da API (fica para outra história do Épico 8); estado do simulador (já coberto indiretamente pela frescura da telemetria). |
| **D4** | As bicicletas `RETIRADA` contam para o total da frota? | **Não.** A taxa de disponibilidade usa a frota ativa (`total − RETIRADA`). O contador de `RETIRADA` continua visível. | Incluir no total (a taxa desceria a cada retirada, mesmo com a frota ativa em perfeitas condições). |

## Regras de negócio

| ID | Regra | Parâmetros e limites |
| :--- | :--- | :--- |
| **BR-DASH-01** | O painel mostra a contagem de bicicletas para **cada um dos 6 estados**, incluindo os que estão a zero. | Estados: `DISPONIVEL`, `RESERVADA`, `EM_USO`, `SUSPEITA_AVARIA`, `MANUTENCAO`, `RETIRADA`. |
| **BR-DASH-02** | Frota ativa = total − `RETIRADA`. Taxa de disponibilidade = `DISPONIVEL / frota ativa`. | Frota ativa 0: a taxa fica vazia (`null`), não 0 %. 12 disponíveis em 15 ativas e 5 retiradas: **80 %**. |
| **BR-DASH-03** | Uma bicicleta da frota ativa está **sem sinal** quando a última leitura tem mais de `stale-after` ou quando nunca enviou leituras. | `stale-after = 60s`: leitura há **60 s está com sinal, há 61 s está sem sinal**. As `RETIRADA` nunca contam. |
| **BR-DASH-04** | Estado global da telemetria: **`OK`** se o broker está ligado e nenhuma bicicleta ativa está sem sinal; **`DEGRADADO`** se o broker está ligado e algumas (mas não todas) estão sem sinal; **`FALHA`** se o broker está desligado ou todas as bicicletas ativas estão sem sinal. | Frota ativa vazia com broker ligado: `OK`. |
| **BR-DASH-05** | Estado do broker MQTT: `UP` ou `DOWN`. Quando a ligação MQTT não está configurada (sem `mober.telemetry.mqtt.host`), o broker aparece como `DESATIVADO`, que conta como `FALHA` na telemetria. | Também mostra a hora da última leitura recebida de qualquer bicicleta (vazia se nunca houve). |
| **BR-DASH-06** | Taxa de resolução = `CONCLUIDO / total de tickets`. Também mostra os contadores `ABERTO`, `EM_CURSO` e `CONCLUIDO`. | Sem tickets: a taxa fica vazia (`null`). 42 concluídos em 50: **84 %**. |
| **BR-DASH-07** | Só o administrador consulta o painel. | Sem token dá 401; estafeta ou operador dá 403. |

## API (proposta)

| Método | Rota | Respostas |
| :--- | :--- | :--- |
| GET | `/api/admin/dashboard` | 200, 401, 403 |

```json
{
  "generatedAt": "2026-12-12T10:00:00Z",
  "fleet": {
    "byStatus": { "DISPONIVEL": 12, "RESERVADA": 1, "EM_USO": 1, "SUSPEITA_AVARIA": 0, "MANUTENCAO": 1, "RETIRADA": 5 },
    "activeTotal": 15,
    "availabilityRate": 0.80
  },
  "platform": {
    "mqttBroker": "UP",
    "telemetry": {
      "status": "DEGRADADO",
      "lastReadingAt": "2026-12-12T09:59:58Z",
      "staleBicycles": 2,
      "staleAfterSeconds": 60
    }
  },
  "tickets": {
    "byStatus": { "ABERTO": 5, "EM_CURSO": 3, "CONCLUIDO": 42 },
    "total": 50,
    "resolutionRate": 0.84
  }
}
```

A página `admin-dashboard.html` atualiza os dados automaticamente (a cada 15 s), para que uma falha apareça sem ser preciso recarregar a página.
