# language: en
@REQ_SCRUM-38
Feature: Registo e autenticação
  Como utilizador da Mober
  Quero criar conta e iniciar sessão em segurança
  Para aceder apenas às funcionalidades do meu perfil

  @TEST_SCRUM-60
  Scenario: Um estafeta regista-se e consulta o seu perfil
    When me registo com o email "andre@mober.test"
    And inicio sessão com o email "andre@mober.test"
    Then o pedido é aceite
    And o perfil de "andre@mober.test" mostra o role "COURIER"

  @TEST_SCRUM-59
  Scenario: O registo público nunca cria administradores
    When me registo com o email "intruso@mober.test" a pedir o role "ADMIN"
    Then o pedido é aceite
    And a conta "intruso@mober.test" fica com o role "COURIER"

  @TEST_SCRUM-61
  Scenario Outline: Registo recusado com dados inválidos
    When me registo com o nome "<nome>", o email "<email>" e a password "<password>"
    Then o pedido é recusado com o código 400

    Examples:
      | nome | email            | password   |
      |      | ana@mober.test   | password-1 |
      | Ana  | email-sem-arroba | password-1 |
      | Ana  | ana@mober.test   | curta      |

  @TEST_SCRUM-58
  Scenario: Registo recusado com um email já usado
    Given que existe a conta "rita@mober.test" com o role "COURIER"
    When me registo com o email "RITA@mober.test"
    Then o pedido é recusado com o código 409

  @TEST_SCRUM-56
  Scenario Outline: Início de sessão recusado com credenciais erradas
    Given que existe a conta "rita@mober.test" com o role "COURIER"
    When inicio sessão com o email "<email>" e a password "<password>"
    Then o pedido é recusado com o código 401
    And não recebo nenhum token

    Examples:
      | email              | password          |
      | rita@mober.test    | password-errada   |
      | ninguem@mober.test | password-de-teste |

  @TEST_SCRUM-55
  Scenario: Um pedido sem token é recusado
    When consulto o perfil sem token
    Then o pedido é recusado com o código 401

  @TEST_SCRUM-57
  Scenario: A sessão é renovada com um token ainda válido
    Given que o utilizador "eva@mober.test" com o role "COURIER" tem sessão iniciada
    When "eva@mober.test" renova a sessão
    Then o pedido é aceite
    And o perfil de "eva@mober.test" mostra o role "COURIER"
