# language: en
@REQ_SCRUM-120
Feature: Supervisão de tickets de manutenção (US-ADM-02)
  Como administrador da Mober
  Quero supervisionar todos os tickets e gerir exceções urgentes
  Para garantir que nenhum ticket fica esquecido e os SLAs são cumpridos

  Background:
    Given que o administrador da frota tem sessão iniciada
    And que existe o utilizador "carlos@mober.test" com o role "OPERATOR" e sessão iniciada
    And que existe o hub "hub-forum" com a capacidade 5
    And que existe a bicicleta "bike-1" no hub "hub-forum"

  @TEST_SCRUM-149
  @BR-MAN-01
  Scenario: O administrador cria um ticket
    When o administrador cria um ticket "AVARIA" para a bicicleta "bike-1"
    Then os tickets respondem com o código 201
    And o ticket está "ABERTO" com o SLA "DENTRO_DO_PRAZO" e sem responsável

  @TEST_SCRUM-145
  @BR-MAN-01
  Scenario: Não se cria um ticket para uma bicicleta que não existe
    When o administrador cria um ticket "AVARIA" para a bicicleta "bike-9"
    Then os tickets respondem com o código 404

  @TEST_SCRUM-150
  @BR-MAN-02
  Scenario Outline: Só bicicletas paradas recebem tickets manuais
    Given que a bicicleta "bike-1" está no estado "<estado>"
    When o administrador cria um ticket "AVARIA" para a bicicleta "bike-1"
    Then os tickets respondem com o código <código>

    Examples:
      | estado          | código |
      | DISPONIVEL      | 201    |
      | MANUTENCAO      | 201    |
      | RESERVADA       | 409    |
      | EM_USO          | 409    |
      | SUSPEITA_AVARIA | 409    |
      | RETIRADA        | 409    |

  @TEST_SCRUM-147
  @BR-MAN-03
  Scenario: Não se repete um ticket do mesmo tipo por concluir
    When o administrador cria um ticket "AVARIA" para a bicicleta "bike-1"
    And o administrador cria um ticket "AVARIA" para a bicicleta "bike-1"
    Then os tickets respondem com o código 409
    When o administrador cria um ticket "REVISAO_PREVENTIVA" para a bicicleta "bike-1"
    Then os tickets respondem com o código 201

  @TEST_SCRUM-142
  @BR-MAN-03
  Scenario: Um ticket concluído não impede um novo
    Given que a bicicleta "bike-1" tem um ticket concluído
    When o administrador cria um ticket "AVARIA" para a bicicleta "bike-1"
    Then os tickets respondem com o código 201

  @TEST_SCRUM-143
  @BR-MAN-04
  Scenario Outline: Uma avaria ou um acidente impede reservas, uma revisão não
    Given "carlos@mober.test" regista 90 % de bateria na bicicleta "bike-1"
    When o administrador cria um ticket "<tipo>" para a bicicleta "bike-1"
    And o administrador consulta o hub "hub-forum"
    Then o hub "hub-forum" tem <elegíveis> bicicletas elegíveis
    And o hub "hub-forum" tem 4 vagas livres

    Examples:
      | tipo               | elegíveis |
      | AVARIA             | 0         |
      | ACIDENTE           | 0         |
      | REVISAO_PREVENTIVA | 1         |

  @TEST_SCRUM-151
  @BR-MAN-05
  Scenario: Os tickets em risco de violar o SLA destacam-se
    Given que existe a bicicleta "bike-2" no hub "hub-forum"
    And que existe a bicicleta "bike-3" no hub "hub-forum"
    And que existe a bicicleta "bike-4" no hub "hub-forum"
    And que a bicicleta "bike-1" tem um ticket concluído
    And que a bicicleta "bike-2" tem um ticket a 241 minutos do prazo
    And que a bicicleta "bike-3" tem um ticket a 239 minutos do prazo
    And que a bicicleta "bike-4" tem um ticket a -1 minutos do prazo
    When o administrador lista os tickets
    Then a lista de tickets mostra por ordem as bicicletas "bike-4, bike-3, bike-2, bike-1"
    And a lista de tickets mostra por ordem os SLA "ATRASADO, EM_RISCO, DENTRO_DO_PRAZO, CUMPRIDO"
    When o administrador lista os tickets com o SLA "EM_RISCO"
    Then a lista de tickets mostra por ordem as bicicletas "bike-3"

  @TEST_SCRUM-148
  @BR-MAN-06
  Scenario: O administrador atribui um ticket urgente e depois reatribui-o
    Given que existe o utilizador "dina@mober.test" com o role "OPERATOR" e sessão iniciada
    And que a bicicleta "bike-1" tem um ticket a 30 minutos do prazo
    When o administrador atribui o ticket da bicicleta "bike-1" a "carlos@mober.test"
    Then os tickets respondem com o código 200
    And o ticket está "EM_CURSO" e o responsável é "carlos@mober.test"
    When o administrador atribui o ticket da bicicleta "bike-1" a "dina@mober.test"
    Then os tickets respondem com o código 200
    And o ticket está "EM_CURSO" e o responsável é "dina@mober.test"

  @TEST_SCRUM-152
  @BR-MAN-06
  Scenario: Não se atribui um ticket a um estafeta
    Given que existe o utilizador "andre@mober.test" com o role "COURIER" e sessão iniciada
    And que a bicicleta "bike-1" tem um ticket a 30 minutos do prazo
    When o administrador atribui o ticket da bicicleta "bike-1" a "andre@mober.test"
    Then os tickets respondem com o código 409

  @TEST_SCRUM-146
  @BR-MAN-06
  Scenario: Não se atribui um ticket concluído
    Given que a bicicleta "bike-1" tem um ticket concluído
    When o administrador atribui o ticket da bicicleta "bike-1" a "carlos@mober.test"
    Then os tickets respondem com o código 409

  @TEST_SCRUM-144
  @BR-MAN-07
  Scenario: Um operador não supervisiona tickets
    When "carlos@mober.test" tenta listar os tickets
    Then os tickets respondem com o código 403
    When "carlos@mober.test" tenta criar um ticket "AVARIA" para a bicicleta "bike-1"
    Then os tickets respondem com o código 403
