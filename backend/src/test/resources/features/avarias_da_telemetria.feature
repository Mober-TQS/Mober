# language: pt
@REQ_SCRUM-300
Funcionalidade: Tratar as avarias comunicadas pela bicicleta
  Como administrador da Möber
  Quero que uma avaria detetada pela telemetria impeça logo a bicicleta de ser usada e abra um ticket
  Para nenhum estafeta andar numa bicicleta perigosa nem pagar por ela

  Contexto:
    Dado que o administrador da frota tem sessão iniciada
    E que existe o utilizador "andre@mober.test" com o role "COURIER" e sessão iniciada
    E que existe o utilizador "carlos@mober.test" com o role "OPERATOR" e sessão iniciada
    E que existe o hub "hub-forum" com a capacidade 3
    E que existe a bicicleta "bike-1" no hub "hub-forum"
    E "carlos@mober.test" regista 90 % de bateria na bicicleta "bike-1"

  @TEST_SCRUM-339
  @BR-TEL-04
  Cenário: Uma bicicleta parada com avaria fica impedida e ganha um ticket
    Quando a bicicleta "bike-1" comunica a avaria "BRAKE_WEAR"
    E o administrador lista os tickets
    Então há um só ticket aberto da bicicleta "bike-1", com origem na telemetria
    Quando "andre@mober.test" tenta reservar a bicicleta "bike-1"
    Então a reserva é recusada porque a bicicleta não é elegível

  @TEST_SCRUM-340
  @BR-TEL-07
  Cenário: A avaria de uma bicicleta reservada cancela a reserva e devolve o dinheiro
    Dado que "andre@mober.test" reservou a bicicleta "bike-1"
    Quando a bicicleta "bike-1" comunica a avaria "FLAT_TIRE"
    Então "andre@mober.test" não fica com nenhuma reserva ativa
    E "andre@mober.test" tem um pagamento "RESERVATION_REFUND" de 5,00 € com estado "SUCCEEDED"
    E "andre@mober.test" tem um pagamento "DEPOSIT_RELEASE" de 10,00 € com estado "RELEASED"

  @TEST_SCRUM-336
  @BR-TEL-05
  Cenário: Uma avaria crítica termina a viagem sem custo
    Dado que "andre@mober.test" está em viagem com a bicicleta "bike-1"
    Quando a bicicleta "bike-1" comunica a avaria "BATTERY_OVERHEAT"
    E "andre@mober.test" consulta a viagem em curso
    Então não há nenhuma viagem em curso
    E "andre@mober.test" tem um pagamento "RESERVATION_REFUND" de 5,00 € com estado "SUCCEEDED"
    E "andre@mober.test" tem um pagamento "DEPOSIT_RELEASE" de 10,00 € com estado "RELEASED"
    Quando o administrador consulta a bicicleta "bike-1"
    Então a bicicleta "bike-1" está "SUSPEITA_AVARIA" fora de qualquer hub

  @TEST_SCRUM-337
  @BR-TEL-04 @BR-TEL-06
  Cenário: Um aviso durante a viagem deixa o estafeta chegar ao destino
    Dado que "andre@mober.test" está em viagem com a bicicleta "bike-1"
    Quando a bicicleta "bike-1" comunica a avaria "BRAKE_WEAR"
    E o administrador consulta a bicicleta "bike-1"
    Então a bicicleta "bike-1" tem o estado "EM_USO"
    Quando o administrador lista os tickets
    Então há um só ticket aberto da bicicleta "bike-1", com origem na telemetria
    Quando "andre@mober.test" devolve a bicicleta no hub "hub-forum" com Idempotency-Key "devolucao-com-aviso"
    Então a devolução responde com o código 200
    Quando "andre@mober.test" tenta reservar a bicicleta "bike-1"
    Então a reserva é recusada porque a bicicleta não é elegível

  @TEST_SCRUM-338
  @BR-TEL-08
  Cenário: Depois de o operador fechar o ticket, a mesma avaria ainda por limpar não abre outro
    Dado a bicicleta "bike-1" comunica a avaria "BRAKE_WEAR"
    E o utilizador "carlos@mober.test" assume o ticket "AVARIA" da bicicleta "bike-1"
    E o utilizador "carlos@mober.test" fecha o ticket "AVARIA" da bicicleta "bike-1" com as notas "Pastilhas substituídas"
    Quando a bicicleta "bike-1" comunica a avaria "BRAKE_WEAR"
    E o administrador consulta a bicicleta "bike-1"
    Então a bicicleta "bike-1" não é elegível para reserva
    Quando a bicicleta "bike-1" confirma a ausência de avarias
    E o administrador consulta a bicicleta "bike-1"
    Então a bicicleta "bike-1" é elegível para reserva
