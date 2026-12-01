# language: pt
@REQ_SCRUM-38
Funcionalidade: Gestão de contas e permissões (US-ADM-03)
  Como administrador da Mober
  Quero gerir contas de utilizadores e funcionários e respetivas permissões
  Para controlar quem acede às funcionalidades de estafeta, operador de terreno ou admin

  Contexto:
    Dado que o administrador tem sessão iniciada

  @TEST_SCRUM-63
  Cenário: O administrador cria a conta de um operador de terreno
    Quando o administrador cria a conta "carlos@mober.test" com o role "OPERATOR"
    Então o pedido é aceite
    E "carlos@mober.test" consegue iniciar sessão com o role "OPERATOR"

  @TEST_SCRUM-65
  Esquema do Cenário: Quem não é administrador não gere contas
    Dado que o utilizador "<email>" com o role "<role>" tem sessão iniciada
    Quando "<email>" tenta listar, criar e alterar contas
    Então todos os pedidos são recusados com o código 403
    E nenhuma conta é criada nem alterada

    Exemplos:
      | email             | role     |
      | andre@mober.test  | COURIER  |
      | carlos@mober.test | OPERATOR |

  @TEST_SCRUM-62
  Cenário: A mudança de role aplica-se de imediato à sessão já iniciada
    Dado que o utilizador "carlos@mober.test" com o role "OPERATOR" tem sessão iniciada
    Quando o administrador muda o role de "carlos@mober.test" para "ADMIN"
    Então "carlos@mober.test" pode listar contas
    Quando o administrador muda o role de "carlos@mober.test" para "OPERATOR"
    Então "carlos@mober.test" não pode listar contas

  @TEST_SCRUM-64
  Cenário: Uma conta suspensa perde o acesso
    Dado que o utilizador "sam@mober.test" com o role "COURIER" tem sessão iniciada
    Quando o administrador suspende a conta "sam@mober.test"
    Então a sessão já iniciada por "sam@mober.test" deixa de ser aceite
    Quando inicio sessão com o email "sam@mober.test"
    Então o pedido é recusado com o código 423
    E não recebo nenhum token

  @TEST_SCRUM-66
  Cenário: Uma conta reativada recupera o acesso
    Dado que existe a conta "sam@mober.test" com o role "COURIER"
    E o administrador suspende a conta "sam@mober.test"
    Quando o administrador reativa a conta "sam@mober.test"
    Então "sam@mober.test" consegue iniciar sessão com o role "COURIER"

  @TEST_SCRUM-67
  Cenário: O administrador não pode suspender a própria conta
    Quando o administrador tenta suspender a própria conta
    Então o pedido é recusado com o código 409
    E "admin@mober.test" consegue iniciar sessão com o role "ADMIN"
