# language: pt
@REQ_SCRUM-118
Funcionalidade: Consulta e assunção de tickets pelo operador (US-OP-01)
  Como operador de terreno
  Quero consultar os tickets em aberto, as bicicletas com problemas e os hubs, e assumir os tickets que vou resolver
  Para organizar a minha rota de intervenção na cidade

  Contexto:
    Dado que o administrador da frota tem sessão iniciada
    E que existe o utilizador "carlos@mober.test" com o role "OPERATOR" e sessão iniciada
    E que existe o utilizador "diogo@mober.test" com o role "OPERATOR" e sessão iniciada
    E que existe o hub "hub-forum" com a capacidade 5
    E que existe a bicicleta "bike-1" no hub "hub-forum"

  @TEST_SCRUM-228
  @BR-MAN-08
  Cenário: O operador consulta os tickets em aberto
    Dado que existe um ticket "AVARIA" aberto para a bicicleta "bike-1"
    Quando o utilizador "carlos@mober.test" consulta os tickets com o estado "ABERTO"
    Então os tickets respondem com o código 200
    E a lista de tickets tem 1 ticket para a bicicleta "bike-1"

  @TEST_SCRUM-232
  @BR-MAN-09
  Cenário: O operador assume um ticket aberto
    Dado que existe um ticket "AVARIA" aberto para a bicicleta "bike-1"
    Quando o utilizador "carlos@mober.test" assume esse ticket
    Então os tickets respondem com o código 200
    E o ticket está "EM_CURSO" atribuído a "carlos@mober.test"

  @TEST_SCRUM-229
  @BR-MAN-10
  Cenário: Outro operador não consegue assumir um ticket já em curso
    Dado que existe um ticket "AVARIA" aberto para a bicicleta "bike-1"
    E o utilizador "carlos@mober.test" assume esse ticket
    Quando o utilizador "diogo@mober.test" assume esse ticket
    Então os tickets respondem com o código 409
    E o ticket está "EM_CURSO" atribuído a "carlos@mober.test"

  @TEST_SCRUM-230
  @BR-MAN-10
  Cenário: Não se assume um ticket que não existe
    Quando o utilizador "carlos@mober.test" assume o ticket 99999
    Então os tickets respondem com o código 404

  @TEST_SCRUM-231
  @BR-MAN-11
  Cenário: Um estafeta não pode consultar nem assumir tickets
    Dado que existe um ticket "AVARIA" aberto para a bicicleta "bike-1"
    E que existe o utilizador "andre@mober.test" com o role "COURIER" e sessão iniciada
    Quando o utilizador "andre@mober.test" consulta os tickets com o estado "ABERTO"
    Então os tickets respondem com o código 403
    Quando o utilizador "andre@mober.test" assume esse ticket
    Então os tickets respondem com o código 403
