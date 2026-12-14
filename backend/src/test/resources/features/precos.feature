# language: pt
@REQ_SCRUM-121
Funcionalidade: Configurar a caução e o preço por quilómetro
  Como administrador da Mober
  Quero configurar os valores de caução e o preço por quilómetro
  Para manter o modelo comercial da empresa atualizado

  Contexto:
    Dado que o administrador da frota tem sessão iniciada
    E que existe o utilizador "andre@mober.test" com o role "COURIER" e sessão iniciada
    E que existe o utilizador "carlos@mober.test" com o role "OPERATOR" e sessão iniciada
    E "andre@mober.test" consulta as tarifas
    E as tarifas mostram a caução de "10.00" € e o preço de "0.07" € por quilómetro

  @BR-ADM04-02
  Cenário: O administrador altera os valores
    Quando o administrador define a caução em "15.50" € e o preço por quilómetro em "0.095" €
    Então a alteração das tarifas responde com o código 200
    Quando "andre@mober.test" consulta as tarifas
    Então as tarifas mostram a caução de "15.50" € e o preço de "0.095" € por quilómetro

  @BR-ADM04-01
  Esquema do Cenário: Uma alteração inválida não muda nada
    Quando o administrador define a caução em "<caucao>" € e o preço por quilómetro em "<preco>" €
    Então a alteração das tarifas responde com o código 400
    Quando "andre@mober.test" consulta as tarifas
    Então as tarifas mostram a caução de "10.00" € e o preço de "0.07" € por quilómetro
    E não fica nenhuma alteração no histórico das tarifas

    Exemplos:
      | caucao | preco  |
      | 1.000  | 0.095  |
      | 20.00  | 0      |
      | 20.00  | 0.0001 |

  @BR-ADM04-04
  Esquema do Cenário: O estafeta e o operador não podem alterar os valores
    Quando "<email>" tenta definir a caução em "20.00" € e o preço por quilómetro em "0.10" €
    Então a alteração das tarifas responde com o código 403
    Quando "<email>" consulta as tarifas
    Então as tarifas mostram a caução de "10.00" € e o preço de "0.07" € por quilómetro
    E não fica nenhuma alteração no histórico das tarifas

    Exemplos:
      | email             |
      | andre@mober.test  |
      | carlos@mober.test |

  @BR-ADM04-06
  Cenário: A reserva é recusada se os valores mudaram
    Dado que existe o hub "hub-forum" com a capacidade 3
    E que existe a bicicleta "bike-1" no hub "hub-forum"
    E "carlos@mober.test" regista 90 % de bateria na bicicleta "bike-1"
    Quando o administrador define a caução em "15.50" € e o preço por quilómetro em "0.095" €
    Então a alteração das tarifas responde com o código 200
    Quando "andre@mober.test" reserva a bicicleta "bike-1" aceitando a caução de "10.00" € e o preço de "0.07" € por quilómetro
    Então a reserva é recusada porque os valores mudaram
    E "andre@mober.test" não fica com nenhum pagamento nem caução
    E "andre@mober.test" não fica com nenhuma reserva ativa
    E a bicicleta "bike-1" continua disponível
    Quando "andre@mober.test" reserva a bicicleta "bike-1" aceitando a caução de "15.50" € e o preço de "0.095" € por quilómetro
    Então a reserva responde com o código 201
    E a reserva indica a caução de "15.50" € e o preço de "0.095" € por quilómetro
    E "andre@mober.test" fica com um só pagamento e uma só caução
