# language: pt
@REQ_SCRUM-117
Funcionalidade: Reportar uma avaria durante a viagem
  Como estafeta
  Quero reportar uma avaria na bicicleta que estou a usar, onde quer que esteja
  Para terminar a viagem, trocar de bicicleta e impedir que outros a escolham

  Contexto:
    Dado que o administrador da frota tem sessão iniciada
    E que existe o utilizador "andre@mober.test" com o role "COURIER" e sessão iniciada
    E que existe o utilizador "carlos@mober.test" com o role "OPERATOR" e sessão iniciada
    E que existe o hub "hub-forum" com a capacidade 3
    E que existe a bicicleta "bike-1" no hub "hub-forum"
    E que existe a bicicleta "bike-2" no hub "hub-forum"
    E "carlos@mober.test" regista 90 % de bateria na bicicleta "bike-1"
    E "carlos@mober.test" regista 90 % de bateria na bicicleta "bike-2"

  @TEST_SCRUM-195
  @BR-EST08-07
  Cenário: O estafeta reporta a avaria no meio da rua
    Dado que "andre@mober.test" está em viagem com a bicicleta "bike-1"
    Quando "andre@mober.test" reporta a avaria "Travão traseiro não trava" na latitude "40.6412" e longitude "-8.6501"
    Então o reporte responde com o código 201
    Quando "andre@mober.test" consulta a viagem em curso
    Então não há nenhuma viagem em curso
    Quando o administrador consulta a bicicleta "bike-1"
    Então a bicicleta "bike-1" está "SUSPEITA_AVARIA" fora de qualquer hub
    Quando o administrador lista os tickets
    Então há um ticket aberto da bicicleta "bike-1" reportado por "andre@mober.test" na latitude "40.6412" e longitude "-8.6501"

  @TEST_SCRUM-198
  @BR-EST08-05
  Cenário: O reporte sem localização é aceite
    Dado que "andre@mober.test" está em viagem com a bicicleta "bike-1"
    Quando "andre@mober.test" reporta a avaria "Pneu furado" sem localização
    Então o reporte responde com o código 201

  @TEST_SCRUM-199
  @BR-EST08-04 @BR-EST08-05
  Cenário: Um reporte sem descrição ou com meia localização é recusado e a viagem continua
    Dado que "andre@mober.test" está em viagem com a bicicleta "bike-1"
    Quando "andre@mober.test" reporta a avaria "" sem localização
    Então o reporte responde com o código 400
    Quando "andre@mober.test" reporta a avaria "Pneu furado" só com a latitude "40.6412"
    Então o reporte responde com o código 400
    Quando o administrador consulta a bicicleta "bike-1"
    Então a bicicleta "bike-1" tem o estado "EM_USO"

  @TEST_SCRUM-194
  @BR-EST08-06
  Cenário: Sem viagem em curso não se reporta
    Quando "andre@mober.test" reporta a avaria "Pneu furado" sem localização
    Então o reporte responde com o código 409

  @TEST_SCRUM-200
  @BR-EST08-06 @BR-EST08-07
  Cenário: Um segundo reporte da mesma viagem é recusado
    Dado que "andre@mober.test" está em viagem com a bicicleta "bike-1"
    E "andre@mober.test" reporta a avaria "Pneu furado" sem localização
    Quando "andre@mober.test" reporta a avaria "Pneu furado" sem localização
    Então o reporte responde com o código 409
    Quando o administrador lista os tickets
    Então a lista de tickets mostra por ordem as bicicletas "bike-1"

  @TEST_SCRUM-197
  @BR-EST08-07
  Cenário: Depois de reportar, o estafeta troca de bicicleta
    Dado que "andre@mober.test" está em viagem com a bicicleta "bike-1"
    E "andre@mober.test" reporta a avaria "Pneu furado" sem localização
    E que "andre@mober.test" reservou a bicicleta "bike-2"
    Quando "andre@mober.test" levanta a bicicleta reservada
    Então o levantamento responde com o código 201

  @TEST_SCRUM-196
  @BR-EST08-07
  Cenário: A bicicleta reportada não pode ser reservada
    Dado que "andre@mober.test" está em viagem com a bicicleta "bike-1"
    E "andre@mober.test" reporta a avaria "Pneu furado" sem localização
    Quando "andre@mober.test" tenta reservar a bicicleta "bike-1"
    Então a reserva é recusada porque a bicicleta não é elegível
