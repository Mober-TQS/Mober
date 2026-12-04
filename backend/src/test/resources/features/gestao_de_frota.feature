# language: en
@REQ_SCRUM-52
Feature: Criação de hubs e bicicletas no sistema (US-ADM-01)
  Como administrador da Mober
  Quero registar novos hubs e novas bicicletas, bem como desativar, ativar ou retirar bicicletas
  Para gerir o inventário total da frota

  Background:
    Given que o administrador da frota tem sessão iniciada

  # --------------------------------------------------------------------------- Hubs

  @BR-INV-01
  @TEST_SCRUM-91
  Scenario: O administrador cria um hub
    When o administrador cria o hub "hub-forum" com o nome "Forum Aveiro", latitude "40.6412", longitude "-8.6501" e capacidade 3
    Then a frota responde com o código 201
    And o hub "hub-forum" tem 3 vagas livres

  @BR-INV-01
  @TEST_SCRUM-80
  Scenario: Um hub aceita os valores-limite
    When o administrador cria o hub "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa" com o nome "Limite", latitude "90", longitude "-180" e capacidade 1
    Then a frota responde com o código 201

  @BR-INV-01
  @TEST_SCRUM-81
  Scenario Outline: Um hub com dados inválidos é recusado
    When o administrador cria o hub "<identificador>" com o nome "<nome>", latitude "<latitude>", longitude "<longitude>" e capacidade <capacidade>
    Then a frota responde com o código 400
    When o administrador lista os hubs
    Then a lista de hubs está vazia

    Examples:
      | identificador | nome  | latitude | longitude | capacidade |
      | hub-a         | Hub A | 40.6     | -8.6      | 0          |
      | hub-a         | Hub A | 90.0001  | -8.6      | 3          |
      | hub-a         | Hub A | 40.6     | -180.0001 | 3          |
      | hub/a         | Hub A | 40.6     | -8.6      | 3          |
      | aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa | Hub A | 40.6     | -8.6      | 3          |
      | hub-a         |       | 40.6     | -8.6      | 3          |

  @BR-INV-01
  @TEST_SCRUM-87
  Scenario: Um hub com o mesmo identificador é recusado
    Given que existe o hub "hub-forum" com a capacidade 3
    When o administrador cria o hub "hub-forum" com o nome "Outro nome", latitude "40.6", longitude "-8.6" e capacidade 3
    Then a frota responde com o código 409

  @BR-INV-01
  @TEST_SCRUM-102
  Scenario: Um hub com o mesmo nome, sem distinguir maiúsculas, é recusado
    Given que existe o hub "hub-forum" com a capacidade 3
    When o administrador cria o hub "hub-outro" com o nome "HUB HUB-FORUM", latitude "40.6", longitude "-8.6" e capacidade 3
    Then a frota responde com o código 409

  # --------------------------------------------------------------------------- Registo de bicicletas

  @BR-INV-02 @BR-INV-03 @BR-INV-08
  @TEST_SCRUM-98
  Scenario: O administrador regista uma bicicleta num hub
    Given que existe o hub "hub-forum" com a capacidade 3
    When o administrador regista a bicicleta "mober-bike-0001" no hub "hub-forum"
    Then a frota responde com o código 201
    And a bicicleta "mober-bike-0001" está "DISPONIVEL" no hub "hub-forum"
    And a bateria da bicicleta "mober-bike-0001" é desconhecida e não é elegível para reserva
    When o administrador consulta o hub "hub-forum"
    Then o hub "hub-forum" tem 2 vagas livres

  @BR-INV-03
  @TEST_SCRUM-84
  Scenario: Registar uma bicicleta num hub que não existe
    When o administrador regista a bicicleta "mober-bike-0001" no hub "hub-inexistente"
    Then a frota responde com o código 404

  @BR-INV-04
  @TEST_SCRUM-101
  Scenario: A última vaga do hub ainda aceita uma bicicleta
    Given que existe o hub "hub-forum" com a capacidade 3
    And que existe a bicicleta "mober-bike-0001" no hub "hub-forum"
    And que existe a bicicleta "mober-bike-0002" no hub "hub-forum"
    When o administrador regista a bicicleta "mober-bike-0003" no hub "hub-forum"
    Then a frota responde com o código 201
    When o administrador consulta o hub "hub-forum"
    Then o hub "hub-forum" tem 0 vagas livres

  @BR-INV-04
  @TEST_SCRUM-95
  Scenario: Um hub cheio recusa mais bicicletas
    Given que existe o hub "hub-forum" com a capacidade 1
    And que existe a bicicleta "mober-bike-0001" no hub "hub-forum"
    When o administrador regista a bicicleta "mober-bike-0002" no hub "hub-forum"
    Then a frota responde com o código 409
    And a resposta da frota explica que "O hub não tem vagas livres"
    When o administrador consulta o hub "hub-forum"
    Then o hub "hub-forum" tem 0 vagas livres

  @BR-INV-02
  @TEST_SCRUM-89
  Scenario: Uma bicicleta com o identificador de outra é recusada
    Given que existe o hub "hub-forum" com a capacidade 3
    And que existe a bicicleta "mober-bike-0001" no hub "hub-forum"
    When o administrador regista a bicicleta "mober-bike-0001" no hub "hub-forum"
    Then a frota responde com o código 409

  @BR-INV-02
  @TEST_SCRUM-104
  Scenario Outline: Uma bicicleta com identificador inválido é recusada
    Given que existe o hub "hub-forum" com a capacidade 3
    When o administrador regista a bicicleta "<identificador>" no hub "hub-forum"
    Then a frota responde com o código 400

    Examples:
      | identificador   |
      | mober/bike-0001 |
      | aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa |

  # --------------------------------------------------------------------------- Desativar, ativar e retirar

  @BR-INV-05
  @TEST_SCRUM-86
  Scenario: Desativar uma bicicleta liberta a vaga do hub
    Given que existe o hub "hub-forum" com a capacidade 3
    And que existe a bicicleta "mober-bike-0001" no hub "hub-forum"
    When o administrador pede o estado "MANUTENCAO" para a bicicleta "mober-bike-0001"
    Then a frota responde com o código 200
    And a bicicleta "mober-bike-0001" está "MANUTENCAO" fora de qualquer hub
    When o administrador consulta o hub "hub-forum"
    Then o hub "hub-forum" tem 3 vagas livres

  @BR-INV-06
  @TEST_SCRUM-96
  Scenario: Ativar uma bicicleta coloca-a num hub com vaga
    Given que existe o hub "hub-forum" com a capacidade 3
    And que existe a bicicleta "mober-bike-0001" no hub "hub-forum"
    And que o administrador já pôs a bicicleta "mober-bike-0001" no estado "MANUTENCAO"
    When o administrador pede o estado "DISPONIVEL" para a bicicleta "mober-bike-0001" no hub "hub-forum"
    Then a frota responde com o código 200
    And a bicicleta "mober-bike-0001" está "DISPONIVEL" no hub "hub-forum"
    When o administrador consulta o hub "hub-forum"
    Then o hub "hub-forum" tem 2 vagas livres

  @BR-INV-06
  @TEST_SCRUM-103
  Scenario: Ativar uma bicicleta exige indicar o hub
    Given que existe o hub "hub-forum" com a capacidade 3
    And que existe a bicicleta "mober-bike-0001" no hub "hub-forum"
    And que o administrador já pôs a bicicleta "mober-bike-0001" no estado "MANUTENCAO"
    When o administrador pede o estado "DISPONIVEL" para a bicicleta "mober-bike-0001"
    Then a frota responde com o código 400
    When o administrador consulta a bicicleta "mober-bike-0001"
    Then a bicicleta "mober-bike-0001" está "MANUTENCAO" fora de qualquer hub

  @BR-INV-04 @BR-INV-06
  @TEST_SCRUM-94
  Scenario: Ativar uma bicicleta num hub cheio é recusado
    Given que existe o hub "hub-forum" com a capacidade 1
    And que existe a bicicleta "mober-bike-0001" no hub "hub-forum"
    And que existe o hub "hub-cheio" com a capacidade 1
    And que existe a bicicleta "mober-bike-0002" no hub "hub-cheio"
    And que o administrador já pôs a bicicleta "mober-bike-0001" no estado "MANUTENCAO"
    When o administrador pede o estado "DISPONIVEL" para a bicicleta "mober-bike-0001" no hub "hub-cheio"
    Then a frota responde com o código 409
    When o administrador consulta a bicicleta "mober-bike-0001"
    Then a bicicleta "mober-bike-0001" está "MANUTENCAO" fora de qualquer hub

  @BR-INV-07
  @TEST_SCRUM-100
  Scenario Outline: Retirar uma bicicleta liberta a vaga e é definitivo
    Given que existe o hub "hub-forum" com a capacidade 3
    And que existe a bicicleta "mober-bike-0001" no hub "hub-forum"
    And que o administrador já pôs a bicicleta "mober-bike-0001" no estado "<estado anterior>"
    When o administrador pede o estado "RETIRADA" para a bicicleta "mober-bike-0001"
    Then a frota responde com o código 200
    And a bicicleta "mober-bike-0001" está "RETIRADA" fora de qualquer hub
    When o administrador consulta o hub "hub-forum"
    Then o hub "hub-forum" tem 3 vagas livres

    Examples:
      | estado anterior |
      | DISPONIVEL      |
      | MANUTENCAO      |

  @BR-INV-07
  @TEST_SCRUM-90
  Scenario Outline: Uma bicicleta retirada nunca mais volta a ser usada
    Given que existe o hub "hub-forum" com a capacidade 3
    And que existe a bicicleta "mober-bike-0001" no hub "hub-forum"
    And que o administrador já pôs a bicicleta "mober-bike-0001" no estado "RETIRADA"
    When o administrador pede o estado "<pedido>" para a bicicleta "mober-bike-0001" no hub "hub-forum"
    Then a frota responde com o código 409
    When o administrador consulta a bicicleta "mober-bike-0001"
    Then a bicicleta "mober-bike-0001" está "RETIRADA" fora de qualquer hub

    Examples:
      | pedido     |
      | DISPONIVEL |
      | MANUTENCAO |
      | RETIRADA   |

  # Desativar uma bicicleta em uso ou com suspeita de avaria é a recolha pelo operador (Épico 7),
  # que fecha o período de uso; o pedido administrativo não o faz.
  @BR-INV-05 @BR-INV-07
  @TEST_SCRUM-99
  Scenario Outline: Uma bicicleta reservada, em uso ou com suspeita de avaria não é retirada nem desativada
    Given que existe o hub "hub-forum" com a capacidade 3
    And que existe a bicicleta "mober-bike-0001" no hub "hub-forum"
    And que a bicicleta "mober-bike-0001" está no estado "<estado>"
    When o administrador pede o estado "<pedido>" para a bicicleta "mober-bike-0001"
    Then a frota responde com o código 409
    And a resposta da frota explica que "<motivo>"
    When o administrador consulta a bicicleta "mober-bike-0001"
    Then a bicicleta "mober-bike-0001" tem o estado "<estado>"

    Examples:
      | estado          | pedido     | motivo                             |
      | RESERVADA       | RETIRADA   | Transição não permitida            |
      | RESERVADA       | MANUTENCAO | Transição não permitida            |
      | EM_USO          | RETIRADA   | Transição não permitida            |
      | EM_USO          | MANUTENCAO | recolha confirmada pelo operador   |
      | SUSPEITA_AVARIA | RETIRADA   | Transição não permitida            |
      | SUSPEITA_AVARIA | MANUTENCAO | recolha confirmada pelo operador   |

  @BR-INV-10
  @TEST_SCRUM-83
  Scenario Outline: O administrador não pode pedir estados dos fluxos de reserva, viagem e avaria
    Given que existe o hub "hub-forum" com a capacidade 3
    And que existe a bicicleta "mober-bike-0001" no hub "hub-forum"
    When o administrador pede o estado "<pedido>" para a bicicleta "mober-bike-0001"
    Then a frota responde com o código 400
    When o administrador consulta a bicicleta "mober-bike-0001"
    Then a bicicleta "mober-bike-0001" está "DISPONIVEL" no hub "hub-forum"

    Examples:
      | pedido          |
      | RESERVADA       |
      | EM_USO          |
      | SUSPEITA_AVARIA |

  # --------------------------------------------------------------------------- Consulta e permissões

  @TEST_SCRUM-85
  Scenario: A lista de bicicletas pode ser filtrada por estado
    Given que existe o hub "hub-forum" com a capacidade 3
    And que existe a bicicleta "mober-bike-0001" no hub "hub-forum"
    And que existe a bicicleta "mober-bike-0002" no hub "hub-forum"
    And que o administrador já pôs a bicicleta "mober-bike-0002" no estado "MANUTENCAO"
    When o administrador lista as bicicletas no estado "MANUTENCAO"
    Then a frota responde com o código 200
    And a lista contém apenas a bicicleta "mober-bike-0002"

  @BR-INV-09
  @TEST_SCRUM-92
  Scenario Outline: Quem não é administrador não cria hubs
    Given que existe o utilizador "<email>" com o role "<role>" e sessão iniciada
    When "<email>" tenta criar o hub "hub-novo"
    Then a frota responde com o código 403
    When o administrador lista os hubs
    Then a lista de hubs está vazia

    Examples:
      | email             | role     |
      | andre@mober.test  | COURIER  |
      | carlos@mober.test | OPERATOR |

  @BR-INV-09
  @TEST_SCRUM-88
  Scenario Outline: Quem não é administrador não regista bicicletas
    Given que existe o hub "hub-forum" com a capacidade 3
    And que existe o utilizador "<email>" com o role "<role>" e sessão iniciada
    When "<email>" tenta registar a bicicleta "mober-bike-0099" no hub "hub-forum"
    Then a frota responde com o código 403
    When o administrador consulta o hub "hub-forum"
    Then o hub "hub-forum" tem 3 vagas livres

    Examples:
      | email             | role     |
      | andre@mober.test  | COURIER  |
      | carlos@mober.test | OPERATOR |

  @BR-INV-09
  @TEST_SCRUM-97
  Scenario Outline: Quem não é administrador não altera o estado de uma bicicleta
    Given que existe o hub "hub-forum" com a capacidade 3
    And que existe a bicicleta "mober-bike-0001" no hub "hub-forum"
    And que existe o utilizador "<email>" com o role "<role>" e sessão iniciada
    When "<email>" tenta pedir o estado "<pedido>" para a bicicleta "mober-bike-0001"
    Then a frota responde com o código 403
    When o administrador consulta a bicicleta "mober-bike-0001"
    Then a bicicleta "mober-bike-0001" está "DISPONIVEL" no hub "hub-forum"

    Examples:
      | email             | role     | pedido     |
      | andre@mober.test  | COURIER  | RETIRADA   |
      | andre@mober.test  | COURIER  | MANUTENCAO |
      | carlos@mober.test | OPERATOR | RETIRADA   |
      | carlos@mober.test | OPERATOR | MANUTENCAO |

  @BR-INV-09
  @TEST_SCRUM-93
  Scenario Outline: O operador consulta a frota mas o estafeta não
    Given que existe o hub "hub-forum" com a capacidade 3
    And que existe o utilizador "<email>" com o role "<role>" e sessão iniciada
    When "<email>" consulta os hubs
    Then a frota responde com o código <código>
    When "<email>" consulta as bicicletas
    Then a frota responde com o código <código>

    Examples:
      | email             | role     | código |
      | carlos@mober.test | OPERATOR | 200    |
      | andre@mober.test  | COURIER  | 403    |

  @BR-INV-09
  @TEST_SCRUM-82
  Scenario: Sem sessão iniciada a frota não é acessível
    When alguém sem sessão consulta os hubs
    Then a frota responde com o código 401
