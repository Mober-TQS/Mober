# language: pt
@REQ_SCRUM-116
Funcionalidade: Consultar vagas para devolver uma bicicleta
  Como estafeta
  Quero conhecer as vagas dos postos ativos
  Para escolher um posto onde possa devolver a bicicleta

  @TEST_SCRUM-190
  Cenário: Um posto vazio tem todas as vagas disponíveis
    Dado que existe um posto ativo chamado "Central" com capacidade para 2 bicicletas
    Quando consulto as bicicletas do posto "Central"
    Então o posto apresenta 2 vagas para devolução

  @TEST_SCRUM-191
  Cenário: Uma bicicleta reservada continua a ocupar uma vaga
    Dado que existe um posto ativo chamado "Central" com capacidade para 2 bicicletas
    E que o posto "Central" tem uma bicicleta no estado "RESERVADA" sem impedimento e com bateria de 100%
    Quando consulto as bicicletas do posto "Central"
    Então o posto apresenta 1 vaga para devolução

  @TEST_SCRUM-188
  Cenário: Um posto cheio não tem vagas para devolução
    Dado que existe um posto ativo chamado "Central" com capacidade para 1 bicicletas
    E que o posto "Central" tem uma bicicleta disponível sem impedimento e com bateria de 100%
    Quando consulto as bicicletas do posto "Central"
    Então o posto apresenta 0 vagas para devolução

  @TEST_SCRUM-189
  Cenário: Um posto inativo não aparece na consulta
    Dado que existe um posto ativo chamado "Central" com capacidade para 2 bicicletas
    E que existe um posto inativo chamado "Norte" com uma bicicleta disponível sem impedimento e bateria de 100%
    Quando consulto as bicicletas do posto "Central"
    Então o posto "Norte" não aparece na consulta
