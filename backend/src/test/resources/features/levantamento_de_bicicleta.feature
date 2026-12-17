# language: pt
@REQ_SCRUM-117
Funcionalidade: Levantar a bicicleta reservada
  Como estafeta
  Quero levantar a bicicleta que reservei
  Para começar a minha viagem

  Contexto:
    Dado que o administrador da frota tem sessão iniciada
    E que existe o utilizador "andre@mober.test" com o role "COURIER" e sessão iniciada
    E que existe o utilizador "carlos@mober.test" com o role "OPERATOR" e sessão iniciada
    E que existe o hub "hub-forum" com a capacidade 3
    E que existe a bicicleta "bike-1" no hub "hub-forum"
    E que existe a bicicleta "bike-2" no hub "hub-forum"
    E "carlos@mober.test" regista 90 % de bateria na bicicleta "bike-1"
    E "carlos@mober.test" regista 90 % de bateria na bicicleta "bike-2"

  @TEST_SCRUM-205
  @BR-EST08-02
  Cenário: O estafeta levanta a bicicleta que reservou
    Dado que "andre@mober.test" reservou a bicicleta "bike-1"
    Quando "andre@mober.test" levanta a bicicleta reservada
    Então o levantamento responde com o código 200
    Quando o administrador consulta a bicicleta "bike-1"
    Então a bicicleta "bike-1" está "EM_USO" fora de qualquer hub
    Quando o administrador consulta o hub "hub-forum"
    Então o hub "hub-forum" tem 2 vagas livres

  @TEST_SCRUM-203
  @BR-EST08-01
  Cenário: Sem a reserva não se levanta a bicicleta reservada por outro estafeta
    Dado que existe o utilizador "beatriz@mober.test" com o role "COURIER" e sessão iniciada
    E que "beatriz@mober.test" reservou a bicicleta "bike-1"
    Quando "andre@mober.test" levanta diretamente a bicicleta "bike-1"
    Então o levantamento responde com o código 409
    Quando o administrador consulta a bicicleta "bike-1"
    Então a bicicleta "bike-1" tem o estado "RESERVADA"

  @TEST_SCRUM-204
  @BR-EST08-03
  Cenário: Não se levanta uma segunda bicicleta durante uma viagem
    Dado que "andre@mober.test" reservou a bicicleta "bike-1"
    E "andre@mober.test" levanta a bicicleta reservada
    E que "andre@mober.test" reservou a bicicleta "bike-2"
    Quando "andre@mober.test" levanta a bicicleta reservada
    Então o levantamento responde com o código 409
    Quando o administrador consulta a bicicleta "bike-2"
    Então a bicicleta "bike-2" tem o estado "RESERVADA"

  @TEST_SCRUM-202
  @BR-EST08-08
  Cenário: Um operador não levanta bicicletas
    Quando "carlos@mober.test" levanta diretamente a bicicleta "bike-1"
    Então o levantamento responde com o código 403
