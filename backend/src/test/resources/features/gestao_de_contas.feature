# language: en
@REQ_SCRUM-38
Feature: Gestão de contas e permissões (US-ADM-03)
  Como administrador da Mober
  Quero gerir contas de utilizadores e funcionários e respetivas permissões
  Para controlar quem acede às funcionalidades de estafeta, operador de terreno ou admin

  Background:
    Given que o administrador tem sessão iniciada

  @TEST_SCRUM-63
  Scenario: O administrador cria a conta de um operador de terreno
    When o administrador cria a conta "carlos@mober.test" com o role "OPERATOR"
    Then o pedido é aceite
    And "carlos@mober.test" consegue iniciar sessão com o role "OPERATOR"

  @TEST_SCRUM-65
  Scenario Outline: Quem não é administrador não gere contas
    Given que o utilizador "<email>" com o role "<role>" tem sessão iniciada
    When "<email>" tenta listar, criar e alterar contas
    Then todos os pedidos são recusados com o código 403
    And nenhuma conta é criada nem alterada

    Examples:
      | email             | role     |
      | andre@mober.test  | COURIER  |
      | carlos@mober.test | OPERATOR |

  @TEST_SCRUM-62
  Scenario: A mudança de role aplica-se de imediato à sessão já iniciada
    Given que o utilizador "carlos@mober.test" com o role "OPERATOR" tem sessão iniciada
    When o administrador muda o role de "carlos@mober.test" para "ADMIN"
    Then "carlos@mober.test" pode listar contas
    When o administrador muda o role de "carlos@mober.test" para "OPERATOR"
    Then "carlos@mober.test" não pode listar contas

  @TEST_SCRUM-64
  Scenario: Uma conta suspensa perde o acesso
    Given que o utilizador "sam@mober.test" com o role "COURIER" tem sessão iniciada
    When o administrador suspende a conta "sam@mober.test"
    Then a sessão já iniciada por "sam@mober.test" deixa de ser aceite
    When inicio sessão com o email "sam@mober.test"
    Then o pedido é recusado com o código 423
    And não recebo nenhum token

  @TEST_SCRUM-66
  Scenario: Uma conta reativada recupera o acesso
    Given que existe a conta "sam@mober.test" com o role "COURIER"
    And o administrador suspende a conta "sam@mober.test"
    When o administrador reativa a conta "sam@mober.test"
    Then "sam@mober.test" consegue iniciar sessão com o role "COURIER"

  @TEST_SCRUM-67
  Scenario: O administrador não pode suspender a própria conta
    When o administrador tenta suspender a própria conta
    Then o pedido é recusado com o código 409
    And "admin@mober.test" consegue iniciar sessão com o role "ADMIN"
