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
  @TEST_SCRUM-311
  Cenário: O administrador altera os valores
    Quando o administrador define a caução em "15.50" € e o preço por quilómetro em "0.095" €
    Então a alteração das tarifas responde com o código 200
    Quando "andre@mober.test" consulta as tarifas
    Então as tarifas mostram a caução de "15.50" € e o preço de "0.095" € por quilómetro

  @BR-ADM04-01
  @TEST_SCRUM-313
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
  @TEST_SCRUM-316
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
  @TEST_SCRUM-314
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

  @BR-ADM04-03
  @TEST_SCRUM-317
  Cenário: As novas viagens usam os valores configurados
    Dado que existe o hub "hub-forum" com a capacidade 3
    E que existe a bicicleta "bike-1" no hub "hub-forum"
    E "carlos@mober.test" regista 90 % de bateria na bicicleta "bike-1"
    Quando o administrador define a caução em "15.50" € e o preço por quilómetro em "0.095" €
    E "andre@mober.test" levanta diretamente a bicicleta "bike-1"
    Então o levantamento direto começa a viagem
    Quando "andre@mober.test" consulta a sua viagem ativa
    Então a viagem ativa indica a caução de "15.50" € e o preço de "0.095" € por quilómetro
    E "andre@mober.test" fica com uma só caução, de "15.50" €
    Dado a viagem ativa de "andre@mober.test" acumulou 60,00 km percorridos sem atraso
    Quando "andre@mober.test" devolve a bicicleta no hub "hub-forum" com Idempotency-Key "precos-novas"
    Então a devolução responde com o código 200
    E o resumo da devolução indica custo total de 5,70 €, taxa de reserva deduzida de 0,00 € e valor cobrado de 5,70 €

  @BR-ADM04-03
  @TEST_SCRUM-315
  Cenário: Uma viagem em curso mantém os seus valores
    Dado que existe o hub "hub-forum" com a capacidade 3
    E que existe a bicicleta "bike-1" no hub "hub-forum"
    E "carlos@mober.test" regista 90 % de bateria na bicicleta "bike-1"
    Quando o administrador define a caução em "12.00" € e o preço por quilómetro em "0.095" €
    E "andre@mober.test" levanta diretamente a bicicleta "bike-1"
    Então o levantamento direto começa a viagem
    Quando o administrador define a caução em "20.00" € e o preço por quilómetro em "0.200" €
    Então a alteração das tarifas responde com o código 200
    Quando "andre@mober.test" consulta a sua viagem ativa
    Então a viagem ativa indica a caução de "12.00" € e o preço de "0.095" € por quilómetro
    Dado a viagem ativa de "andre@mober.test" acumulou 60,00 km percorridos sem atraso
    Quando "andre@mober.test" devolve a bicicleta no hub "hub-forum" com Idempotency-Key "precos-em-curso"
    Então a devolução responde com o código 200
    E o resumo da devolução indica custo total de 5,70 €, taxa de reserva deduzida de 0,00 € e valor cobrado de 5,70 €

  @BR-ADM04-03
  @TEST_SCRUM-310
  Cenário: Os valores da reserva mantêm-se no levantamento
    Dado que existe o hub "hub-forum" com a capacidade 3
    E que existe a bicicleta "bike-1" no hub "hub-forum"
    E "carlos@mober.test" regista 90 % de bateria na bicicleta "bike-1"
    Quando o administrador define a caução em "12.00" € e o preço por quilómetro em "0.095" €
    E "andre@mober.test" reserva a bicicleta "bike-1"
    Então a reserva responde com o código 201
    Quando o administrador define a caução em "20.00" € e o preço por quilómetro em "0.200" €
    E "andre@mober.test" levanta a bicicleta reservada
    Então o levantamento responde com o código 201
    Quando "andre@mober.test" consulta a sua viagem ativa
    Então a viagem ativa indica a caução de "12.00" € e o preço de "0.095" € por quilómetro
    E "andre@mober.test" fica com uma só caução, de "12.00" €
    Dado a viagem ativa de "andre@mober.test" acumulou 60,00 km percorridos sem atraso
    Quando "andre@mober.test" devolve a bicicleta no hub "hub-forum" com Idempotency-Key "precos-reserva"
    Então a devolução responde com o código 200
    E o resumo da devolução indica custo total de 5,70 €, taxa de reserva deduzida de 5,00 € e valor cobrado de 0,70 €

  @BR-ADM04-06
  @TEST_SCRUM-312
  Cenário: O levantamento é recusado se os valores mudaram
    Dado que existe o hub "hub-forum" com a capacidade 3
    E que existe a bicicleta "bike-1" no hub "hub-forum"
    E "carlos@mober.test" regista 90 % de bateria na bicicleta "bike-1"
    Quando o administrador define a caução em "15.50" € e o preço por quilómetro em "0.095" €
    E "andre@mober.test" levanta diretamente a bicicleta "bike-1" aceitando a caução de "10.00" € e o preço de "0.07" € por quilómetro
    Então o levantamento é recusado porque os valores mudaram
    E "andre@mober.test" não fica com nenhum pagamento nem caução
    E a bicicleta "bike-1" continua disponível
    Quando "andre@mober.test" levanta diretamente a bicicleta "bike-1" aceitando a caução de "15.50" € e o preço de "0.095" € por quilómetro
    Então o levantamento direto começa a viagem
    E "andre@mober.test" fica com uma só caução, de "15.50" €
    Dado a viagem ativa de "andre@mober.test" acumulou 60,00 km percorridos sem atraso
    Quando "andre@mober.test" devolve a bicicleta no hub "hub-forum" com Idempotency-Key "precos-recusa"
    Então a devolução responde com o código 200
    E o resumo da devolução indica custo total de 5,70 €, taxa de reserva deduzida de 0,00 € e valor cobrado de 5,70 €
