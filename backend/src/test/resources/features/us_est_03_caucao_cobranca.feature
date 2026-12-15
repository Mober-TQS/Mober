# language: pt
@REQ_SCRUM-112
Funcionalidade: Caução na reserva e cobrança pela distância percorrida
  Como estafeta
  Quero pagar a taxa de reserva com autorização de caução e ser cobrado pela distância percorrida na devolução
  Para utilizar as bicicletas de forma transparente e sem cobranças duplicadas

  Contexto:
    Dado que o administrador da frota tem sessão iniciada
    E que existe o utilizador "andre@mober.test" com o role "COURIER" e sessão iniciada
    E que existe o utilizador "carlos@mober.test" com o role "OPERATOR" e sessão iniciada
    E que existe o hub "hub-forum" com a capacidade 3
    E que existe o hub "hub-glicinias" com a capacidade 2
    E que existe a bicicleta "bike-1" no hub "hub-forum"
    E que existe a bicicleta "bike-2" no hub "hub-forum"
    E "carlos@mober.test" regista 90 % de bateria na bicicleta "bike-1"
    E "carlos@mober.test" regista 90 % de bateria na bicicleta "bike-2"

  @BR-EST03-01
  @TEST_SCRUM-323
  Cenário: Reserva normal cobra taxa de reserva de 5,00 € e autoriza caução de 10,00 €
    Quando "andre@mober.test" reserva a bicicleta "bike-1"
    Então a reserva responde com o código 201
    E o resumo da reserva indica taxa de reserva de 5,00 € e caução no estado "AUTHORIZED"
    E "andre@mober.test" tem um pagamento "RESERVATION_FEE" de 5,00 € com estado "SUCCEEDED"

  @BR-EST03-02
  @TEST_SCRUM-327
  Cenário: Falha no pagamento ou autorização da caução impede a reserva da bicicleta
    Dado que o meio de pagamento de "andre@mober.test" falha na autorização
    Quando "andre@mober.test" reserva a bicicleta "bike-1"
    Então a reserva responde com o código 409
    Quando o administrador consulta a bicicleta "bike-1"
    Então a bicicleta "bike-1" tem o estado "DISPONIVEL"

  @BR-EST03-03
  @TEST_SCRUM-320
  Cenário: Levantamento direto sem reserva autoriza apenas a caução de 10,00 € sem taxa de reserva
    Quando "andre@mober.test" levanta diretamente a bicicleta "bike-1"
    Então o levantamento responde com o código 200
    Quando "andre@mober.test" consulta a sua viagem ativa
    Então o resumo da viagem ativa indica taxa de reserva aplicada de 0,00 € e caução de 10,00 € no estado "AUTHORIZED"

  @BR-EST03-04
  @TEST_SCRUM-328
  Cenário: Telemetria GPS calcula a distância no servidor e ignora messageId duplicado
    Dado que "andre@mober.test" reservou e levantou a bicicleta "bike-1"
    Quando chega telemetria GPS da bicicleta "bike-1" com messageId "msg-1" na posição 40.6405, -8.6538
    E chega telemetria GPS da bicicleta "bike-1" com messageId "msg-2" na posição 40.6315, -8.6538
    E chega telemetria GPS da bicicleta "bike-1" com messageId "msg-2" na posição 40.6200, -8.6538
    Então a viagem ativa de "andre@mober.test" regista distância aproximada de 1,00 km

  @BR-EST03-05
  @TEST_SCRUM-321
  Cenário: Devolução em hub com vagas cobra diferença acima de 5,00 € e liberta a caução
    Dado que "andre@mober.test" reservou e levantou a bicicleta "bike-1"
    E a viagem ativa de "andre@mober.test" acumulou 100,00 km percorridos sem atraso
    Quando "andre@mober.test" devolve a bicicleta no hub "hub-glicinias" com Idempotency-Key "ret-01"
    Então a devolução responde com o código 200
    E o resumo da devolução indica custo total de 7,00 €, taxa de reserva deduzida de 5,00 € e valor cobrado de 2,00 €
    E o resumo da devolução indica caução no estado "RELEASED"
    Quando o administrador consulta a bicicleta "bike-1"
    Então a bicicleta "bike-1" está "DISPONIVEL" no hub "hub-glicinias"

  @BR-EST03-06
  @TEST_SCRUM-324
  Cenário: Devolução com custo inferior a 5,00 € reembolsa a diferença da taxa de reserva e liberta a caução
    Dado que "andre@mober.test" reservou e levantou a bicicleta "bike-1"
    E a viagem ativa de "andre@mober.test" acumulou 10,00 km percorridos sem atraso
    Quando "andre@mober.test" devolve a bicicleta no hub "hub-glicinias" com Idempotency-Key "ret-02"
    Então a devolução responde com o código 200
    E o resumo da devolução indica custo total de 0,70 €, taxa de reserva deduzida de 5,00 € e reembolso de 4,30 €
    E o resumo da devolução indica caução no estado "RELEASED"

  @BR-EST03-07
  @TEST_SCRUM-322
  Cenário: Devolução em hub cheio é rejeitada com código 409 e mantém a viagem ativa
    Dado que "andre@mober.test" reservou e levantou a bicicleta "bike-1"
    E que o hub "hub-glicinias" está com 100 % de ocupação
    Quando "andre@mober.test" devolve a bicicleta no hub "hub-glicinias" com Idempotency-Key "ret-03"
    Então a devolução responde com o código 409
    Quando o administrador consulta a bicicleta "bike-1"
    Então a bicicleta "bike-1" está "EM_USO" fora de qualquer hub

  @BR-EST03-08
  @TEST_SCRUM-319
  Cenário: Atraso após 10 horas aplica sobretaxa de 2,00 € por cada hora iniciada
    Dado que "andre@mober.test" reservou e levantou a bicicleta "bike-1"
    E a viagem ativa de "andre@mober.test" acumulou 100,00 km percorridos com duração de 10h00m01s
    Quando "andre@mober.test" devolve a bicicleta no hub "hub-glicinias" com Idempotency-Key "ret-04"
    Então a devolução responde com o código 200
    E o resumo da devolução indica sobretaxa de atraso de 2,00 €, custo total de 9,00 € e valor cobrado de 4,00 €

  @BR-EST03-09
  @TEST_SCRUM-325
  Cenário: Repetição da devolução com a mesma Idempotency-Key não duplica cobranças
    Dado que "andre@mober.test" reservou e levantou a bicicleta "bike-1"
    E a viagem ativa de "andre@mober.test" acumulou 100,00 km percorridos sem atraso
    Quando "andre@mober.test" devolve a bicicleta no hub "hub-glicinias" com Idempotency-Key "ret-05"
    E "andre@mober.test" repete a devolução no hub "hub-glicinias" com Idempotency-Key "ret-05"
    Então ambas as devoluções respondem com o código 200 e o mesmo resumo
    E "andre@mober.test" tem apenas 1 pagamento "RIDE_CHARGE" de 2,00 € associado à viagem

  @BR-EST03-10
  @TEST_SCRUM-326
  Cenário: Falha na cobrança final permite a devolução da bicicleta e retentativa posterior com Idempotency-Key liberta a caução
    Dado que "andre@mober.test" reservou e levantou a bicicleta "bike-1"
    E a viagem ativa de "andre@mober.test" acumulou 100,00 km percorridos sem atraso
    E que o meio de pagamento de "andre@mober.test" falha na cobrança final
    Quando "andre@mober.test" devolve a bicicleta no hub "hub-glicinias" com Idempotency-Key "ret-06"
    Então a devolução responde com o código 200
    E o resumo da devolução indica pagamento no estado "FAILED" e caução no estado "AUTHORIZED"
    Quando o administrador consulta a bicicleta "bike-1"
    Então a bicicleta "bike-1" está "DISPONIVEL" no hub "hub-glicinias"
    Dado que o meio de pagamento de "andre@mober.test" volta a aceitar cobranças
    Quando "andre@mober.test" repete o pagamento da viagem com Idempotency-Key "pay-retry-01"
    Então a repetição do pagamento responde com o código 200
    E o resumo do pagamento indica estado "SUCCEEDED" e caução no estado "RELEASED"
