# language: pt
@REQ_SCRUM-38
Funcionalidade: Registo e autenticação
  Como utilizador da Mober
  Quero criar conta e iniciar sessão em segurança
  Para aceder apenas às funcionalidades do meu perfil

  @TEST_SCRUM-60
  Cenário: Um estafeta regista-se e consulta o seu perfil
    Quando me registo com o email "andre@mober.test"
    E inicio sessão com o email "andre@mober.test"
    Então o pedido é aceite
    E o perfil de "andre@mober.test" mostra o role "COURIER"

  @TEST_SCRUM-59
  Cenário: O registo público nunca cria administradores
    Quando me registo com o email "intruso@mober.test" a pedir o role "ADMIN"
    Então o pedido é aceite
    E a conta "intruso@mober.test" fica com o role "COURIER"

  @TEST_SCRUM-61
  Esquema do Cenário: Registo recusado com dados inválidos
    Quando me registo com o nome "<nome>", o email "<email>" e a password "<password>"
    Então o pedido é recusado com o código 400

    Exemplos:
      | nome | email            | password   |
      |      | ana@mober.test   | password-1 |
      | Ana  | email-sem-arroba | password-1 |
      | Ana  | ana@mober.test   | curta      |

  @TEST_SCRUM-58
  Cenário: Registo recusado com um email já usado
    Dado que existe a conta "rita@mober.test" com o role "COURIER"
    Quando me registo com o email "RITA@mober.test"
    Então o pedido é recusado com o código 409

  @TEST_SCRUM-56
  Esquema do Cenário: Início de sessão recusado com credenciais erradas
    Dado que existe a conta "rita@mober.test" com o role "COURIER"
    Quando inicio sessão com o email "<email>" e a password "<password>"
    Então o pedido é recusado com o código 401
    E não recebo nenhum token

    Exemplos:
      | email              | password          |
      | rita@mober.test    | password-errada   |
      | ninguem@mober.test | password-de-teste |

  @TEST_SCRUM-55
  Cenário: Um pedido sem token é recusado
    Quando consulto o perfil sem token
    Então o pedido é recusado com o código 401

  @TEST_SCRUM-57
  Cenário: A sessão é renovada com um token ainda válido
    Dado que o utilizador "eva@mober.test" com o role "COURIER" tem sessão iniciada
    Quando "eva@mober.test" renova a sessão
    Então o pedido é aceite
    E o perfil de "eva@mober.test" mostra o role "COURIER"
