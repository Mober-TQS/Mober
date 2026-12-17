# language: pt
@REQ_SCRUM-359
Funcionalidade: Painel do estafeta com histórico de viagens concluídas e pagamentos
  Como estafeta
  Quero consultar o histórico das minhas viagens concluídas, cauções e movimentos de pagamento
  Para acompanhar os meus gastos e confirmar os valores cobrados

  Contexto:
    Dado que o administrador da frota tem sessão iniciada
    E que existe o utilizador "andre@mober.test" com o role "COURIER" e sessão iniciada
    E que existe o utilizador "carlos@mober.test" com o role "OPERATOR" e sessão iniciada
    E que existe o hub "hub-forum" com a capacidade 3
    E que existe o hub "hub-glicinias" com a capacidade 2
    E que existe a bicicleta "bike-1" no hub "hub-forum"
    E "carlos@mober.test" regista 90 % de bateria na bicicleta "bike-1"

  @TEST_SCRUM-369
  Cenário: Consultar histórico de viagens concluídas e pagamentos do estafeta
    Dado que "andre@mober.test" reservou e levantou a bicicleta "bike-1"
    E a viagem ativa de "andre@mober.test" acumulou 100,00 km percorridos sem atraso
    E "andre@mober.test" devolve a bicicleta no hub "hub-glicinias" com Idempotency-Key "ret-hist-01"
    Quando "andre@mober.test" consulta o seu histórico de viagens concluídas
    Então a consulta do histórico responde com o código 200
    E o histórico de viagens contém 1 viagem concluída da bicicleta "bike-1" com custo total de 7,00 € e caução "RELEASED"
    Quando "andre@mober.test" consulta o seu histórico de pagamentos
    Então a consulta do histórico responde com o código 200
    E o histórico de pagamentos inclui um movimento "RESERVATION_FEE" de 5,00 € e um movimento "RIDE_CHARGE" de 2,00 €

  @TEST_SCRUM-371
  Cenário: Estafeta sem viagens concluídas vê listas vazias no histórico
    Quando "andre@mober.test" consulta o seu histórico de viagens concluídas
    Então a consulta do histórico responde com o código 200
    E a resposta do histórico é uma lista vazia
    Quando "andre@mober.test" consulta o seu histórico de pagamentos
    Então a consulta do histórico responde com o código 200
    E a resposta do histórico é uma lista vazia

  @TEST_SCRUM-370
  Cenário: Utilizador sem perfil de estafeta não pode aceder ao histórico de viagens nem de pagamentos
    Quando "carlos@mober.test" consulta o seu histórico de viagens concluídas
    Então a consulta do histórico responde com o código 403
    Quando "carlos@mober.test" consulta o seu histórico de pagamentos
    Então a consulta do histórico responde com o código 403
