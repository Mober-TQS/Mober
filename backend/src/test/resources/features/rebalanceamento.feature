# language: en
@REQ_SCRUM-53
Feature: Movimentação de bicicletas entre hubs e atualização de bateria (US-OP-03)
  Como operador de terreno
  Quero registar a movimentação de bicicletas entre hubs e atualizações de bateria após troca no local
  Para manter a rede equilibrada antes das horas de ponta

  Background:
    Given que o administrador da frota tem sessão iniciada
    And que existe o utilizador "carlos@mober.test" com o role "OPERATOR" e sessão iniciada

  @BR-INV-11
  @TEST_SCRUM-127
  Scenario: Mover uma bicicleta atualiza logo as vagas dos dois hubs
    Given que existe o hub "hub-forum" com a capacidade 2
    And que existe o hub "hub-estacao" com a capacidade 2
    And que existe a bicicleta "mober-bike-0001" no hub "hub-forum"
    When "carlos@mober.test" move a bicicleta "mober-bike-0001" do hub "hub-forum" para o hub "hub-estacao"
    Then a frota responde com o código 200
    And a bicicleta "mober-bike-0001" está "DISPONIVEL" no hub "hub-estacao"
    When "carlos@mober.test" consulta o hub "hub-forum"
    Then o hub "hub-forum" tem 2 vagas livres
    When "carlos@mober.test" consulta o hub "hub-estacao"
    Then o hub "hub-estacao" tem 1 vaga livre

  @BR-INV-11
  @TEST_SCRUM-125
  Scenario: Mover para um hub cheio é recusado e nada muda
    Given que existe o hub "hub-forum" com a capacidade 2
    And que existe o hub "hub-estacao" com a capacidade 1
    And que existe a bicicleta "mober-bike-0001" no hub "hub-forum"
    And que existe a bicicleta "mober-bike-0002" no hub "hub-estacao"
    When "carlos@mober.test" move a bicicleta "mober-bike-0001" do hub "hub-forum" para o hub "hub-estacao"
    Then a frota responde com o código 409
    When "carlos@mober.test" consulta a bicicleta "mober-bike-0001"
    Then a bicicleta "mober-bike-0001" está "DISPONIVEL" no hub "hub-forum"

  @BR-INV-11
  @TEST_SCRUM-131
  Scenario: Uma bicicleta reservada não se move
    Given que existe o hub "hub-forum" com a capacidade 2
    And que existe o hub "hub-estacao" com a capacidade 2
    And que existe a bicicleta "mober-bike-0001" no hub "hub-forum"
    And que a bicicleta "mober-bike-0001" está no estado "RESERVADA"
    When "carlos@mober.test" move a bicicleta "mober-bike-0001" do hub "hub-forum" para o hub "hub-estacao"
    Then a frota responde com o código 409
    And a resposta da frota explica que "RESERVADA"
    When "carlos@mober.test" consulta a bicicleta "mober-bike-0001"
    Then a bicicleta "mober-bike-0001" está "RESERVADA" no hub "hub-forum"

  @BR-INV-11
  @TEST_SCRUM-130
  Scenario: Indicar o hub de origem errado é recusado
    Given que existe o hub "hub-forum" com a capacidade 2
    And que existe o hub "hub-estacao" com a capacidade 2
    And que existe o hub "hub-oficina" com a capacidade 2
    And que existe a bicicleta "mober-bike-0001" no hub "hub-forum"
    When "carlos@mober.test" move a bicicleta "mober-bike-0001" do hub "hub-oficina" para o hub "hub-estacao"
    Then a frota responde com o código 409
    And a resposta da frota explica que "hub de origem"
    When "carlos@mober.test" consulta a bicicleta "mober-bike-0001"
    Then a bicicleta "mober-bike-0001" está "DISPONIVEL" no hub "hub-forum"

  @BR-INV-12
  @TEST_SCRUM-126
  Scenario: Registar a bateria após a troca torna a bicicleta elegível para reserva
    Given que existe o hub "hub-forum" com a capacidade 2
    And que existe a bicicleta "mober-bike-0001" no hub "hub-forum"
    When "carlos@mober.test" consulta o hub "hub-forum"
    Then o hub "hub-forum" tem 0 bicicletas elegíveis
    When "carlos@mober.test" regista 80 % de bateria na bicicleta "mober-bike-0001"
    Then a frota responde com o código 200
    And a bicicleta "mober-bike-0001" tem a bateria 80 e é elegível para reserva
    When "carlos@mober.test" consulta o hub "hub-forum"
    Then o hub "hub-forum" tem 1 bicicleta elegível

  @BR-INV-12
  @TEST_SCRUM-129
  Scenario: Não se regista a bateria de uma bicicleta em manutenção
    Given que existe o hub "hub-forum" com a capacidade 2
    And que existe a bicicleta "mober-bike-0001" no hub "hub-forum"
    And que o administrador já pôs a bicicleta "mober-bike-0001" no estado "MANUTENCAO"
    When "carlos@mober.test" regista 80 % de bateria na bicicleta "mober-bike-0001"
    Then a frota responde com o código 409
    When "carlos@mober.test" consulta a bicicleta "mober-bike-0001"
    Then a bateria da bicicleta "mober-bike-0001" é desconhecida e não é elegível para reserva

  @BR-INV-13
  @TEST_SCRUM-128
  Scenario: Um estafeta não move bicicletas nem regista a bateria
    Given que existe o utilizador "andre@mober.test" com o role "COURIER" e sessão iniciada
    And que existe o hub "hub-forum" com a capacidade 2
    And que existe o hub "hub-estacao" com a capacidade 2
    And que existe a bicicleta "mober-bike-0001" no hub "hub-forum"
    When "andre@mober.test" move a bicicleta "mober-bike-0001" do hub "hub-forum" para o hub "hub-estacao"
    Then a frota responde com o código 403
    When "andre@mober.test" regista 80 % de bateria na bicicleta "mober-bike-0001"
    Then a frota responde com o código 403
