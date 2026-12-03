# language: pt
@REQ_SCRUM-52
Funcionalidade: Criação de hubs e bicicletas no sistema (US-ADM-01)
  Como administrador da Mober
  Quero registar novos hubs e novas bicicletas, bem como desativar, ativar ou retirar bicicletas
  Para gerir o inventário total da frota

  Contexto:
    Dado que o administrador da frota tem sessão iniciada

  # --------------------------------------------------------------------------- Hubs

  @BR-INV-01
  @TEST_SCRUM-91
  Cenário: O administrador cria um hub
    Quando o administrador cria o hub "hub-forum" com o nome "Forum Aveiro", latitude "40.6412", longitude "-8.6501" e capacidade 3
    Então a frota responde com o código 201
    E o hub "hub-forum" tem 3 vagas livres

  @BR-INV-01
  @TEST_SCRUM-80
  Cenário: Um hub aceita os valores-limite
    Quando o administrador cria o hub "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa" com o nome "Limite", latitude "90", longitude "-180" e capacidade 1
    Então a frota responde com o código 201

  @BR-INV-01
  @TEST_SCRUM-81
  Esquema do Cenário: Um hub com dados inválidos é recusado
    Quando o administrador cria o hub "<identificador>" com o nome "<nome>", latitude "<latitude>", longitude "<longitude>" e capacidade <capacidade>
    Então a frota responde com o código 400
    Quando o administrador lista os hubs
    Então a lista de hubs está vazia

    Exemplos:
      | identificador | nome  | latitude | longitude | capacidade |
      | hub-a         | Hub A | 40.6     | -8.6      | 0          |
      | hub-a         | Hub A | 90.0001  | -8.6      | 3          |
      | hub-a         | Hub A | 40.6     | -180.0001 | 3          |
      | hub/a         | Hub A | 40.6     | -8.6      | 3          |
      | aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa | Hub A | 40.6     | -8.6      | 3          |
      | hub-a         |       | 40.6     | -8.6      | 3          |

  @BR-INV-01
  @TEST_SCRUM-87
  Cenário: Um hub com o mesmo identificador é recusado
    Dado que existe o hub "hub-forum" com a capacidade 3
    Quando o administrador cria o hub "hub-forum" com o nome "Outro nome", latitude "40.6", longitude "-8.6" e capacidade 3
    Então a frota responde com o código 409

  @BR-INV-01
  @TEST_SCRUM-102
  Cenário: Um hub com o mesmo nome, sem distinguir maiúsculas, é recusado
    Dado que existe o hub "hub-forum" com a capacidade 3
    Quando o administrador cria o hub "hub-outro" com o nome "HUB HUB-FORUM", latitude "40.6", longitude "-8.6" e capacidade 3
    Então a frota responde com o código 409

  # --------------------------------------------------------------------------- Registo de bicicletas

  @BR-INV-02 @BR-INV-03 @BR-INV-08
  @TEST_SCRUM-98
  Cenário: O administrador regista uma bicicleta num hub
    Dado que existe o hub "hub-forum" com a capacidade 3
    Quando o administrador regista a bicicleta "mober-bike-0001" no hub "hub-forum"
    Então a frota responde com o código 201
    E a bicicleta "mober-bike-0001" está "DISPONIVEL" no hub "hub-forum"
    E a bateria da bicicleta "mober-bike-0001" é desconhecida e não é elegível para reserva
    Quando o administrador consulta o hub "hub-forum"
    Então o hub "hub-forum" tem 2 vagas livres

  @BR-INV-03
  @TEST_SCRUM-84
  Cenário: Registar uma bicicleta num hub que não existe
    Quando o administrador regista a bicicleta "mober-bike-0001" no hub "hub-inexistente"
    Então a frota responde com o código 404

  @BR-INV-04
  @TEST_SCRUM-101
  Cenário: A última vaga do hub ainda aceita uma bicicleta
    Dado que existe o hub "hub-forum" com a capacidade 3
    E que existe a bicicleta "mober-bike-0001" no hub "hub-forum"
    E que existe a bicicleta "mober-bike-0002" no hub "hub-forum"
    Quando o administrador regista a bicicleta "mober-bike-0003" no hub "hub-forum"
    Então a frota responde com o código 201
    Quando o administrador consulta o hub "hub-forum"
    Então o hub "hub-forum" tem 0 vagas livres

  @BR-INV-04
  @TEST_SCRUM-95
  Cenário: Um hub cheio recusa mais bicicletas
    Dado que existe o hub "hub-forum" com a capacidade 1
    E que existe a bicicleta "mober-bike-0001" no hub "hub-forum"
    Quando o administrador regista a bicicleta "mober-bike-0002" no hub "hub-forum"
    Então a frota responde com o código 409
    E a resposta da frota explica que "O hub não tem vagas livres"
    Quando o administrador consulta o hub "hub-forum"
    Então o hub "hub-forum" tem 0 vagas livres

  @BR-INV-02
  @TEST_SCRUM-89
  Cenário: Uma bicicleta com o identificador de outra é recusada
    Dado que existe o hub "hub-forum" com a capacidade 3
    E que existe a bicicleta "mober-bike-0001" no hub "hub-forum"
    Quando o administrador regista a bicicleta "mober-bike-0001" no hub "hub-forum"
    Então a frota responde com o código 409

  @BR-INV-02
  @TEST_SCRUM-104
  Esquema do Cenário: Uma bicicleta com identificador inválido é recusada
    Dado que existe o hub "hub-forum" com a capacidade 3
    Quando o administrador regista a bicicleta "<identificador>" no hub "hub-forum"
    Então a frota responde com o código 400

    Exemplos:
      | identificador   |
      | mober/bike-0001 |
      | aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa |

  # --------------------------------------------------------------------------- Desativar, ativar e retirar

  @BR-INV-05
  @TEST_SCRUM-86
  Cenário: Desativar uma bicicleta liberta a vaga do hub
    Dado que existe o hub "hub-forum" com a capacidade 3
    E que existe a bicicleta "mober-bike-0001" no hub "hub-forum"
    Quando o administrador pede o estado "MANUTENCAO" para a bicicleta "mober-bike-0001"
    Então a frota responde com o código 200
    E a bicicleta "mober-bike-0001" está "MANUTENCAO" fora de qualquer hub
    Quando o administrador consulta o hub "hub-forum"
    Então o hub "hub-forum" tem 3 vagas livres

  @BR-INV-06
  @TEST_SCRUM-96
  Cenário: Ativar uma bicicleta coloca-a num hub com vaga
    Dado que existe o hub "hub-forum" com a capacidade 3
    E que existe a bicicleta "mober-bike-0001" no hub "hub-forum"
    E que o administrador já pôs a bicicleta "mober-bike-0001" no estado "MANUTENCAO"
    Quando o administrador pede o estado "DISPONIVEL" para a bicicleta "mober-bike-0001" no hub "hub-forum"
    Então a frota responde com o código 200
    E a bicicleta "mober-bike-0001" está "DISPONIVEL" no hub "hub-forum"
    Quando o administrador consulta o hub "hub-forum"
    Então o hub "hub-forum" tem 2 vagas livres

  @BR-INV-06
  @TEST_SCRUM-103
  Cenário: Ativar uma bicicleta exige indicar o hub
    Dado que existe o hub "hub-forum" com a capacidade 3
    E que existe a bicicleta "mober-bike-0001" no hub "hub-forum"
    E que o administrador já pôs a bicicleta "mober-bike-0001" no estado "MANUTENCAO"
    Quando o administrador pede o estado "DISPONIVEL" para a bicicleta "mober-bike-0001"
    Então a frota responde com o código 400
    Quando o administrador consulta a bicicleta "mober-bike-0001"
    Então a bicicleta "mober-bike-0001" está "MANUTENCAO" fora de qualquer hub

  @BR-INV-04 @BR-INV-06
  @TEST_SCRUM-94
  Cenário: Ativar uma bicicleta num hub cheio é recusado
    Dado que existe o hub "hub-forum" com a capacidade 1
    E que existe a bicicleta "mober-bike-0001" no hub "hub-forum"
    E que existe o hub "hub-cheio" com a capacidade 1
    E que existe a bicicleta "mober-bike-0002" no hub "hub-cheio"
    E que o administrador já pôs a bicicleta "mober-bike-0001" no estado "MANUTENCAO"
    Quando o administrador pede o estado "DISPONIVEL" para a bicicleta "mober-bike-0001" no hub "hub-cheio"
    Então a frota responde com o código 409
    Quando o administrador consulta a bicicleta "mober-bike-0001"
    Então a bicicleta "mober-bike-0001" está "MANUTENCAO" fora de qualquer hub

  @BR-INV-07
  @TEST_SCRUM-100
  Esquema do Cenário: Retirar uma bicicleta liberta a vaga e é definitivo
    Dado que existe o hub "hub-forum" com a capacidade 3
    E que existe a bicicleta "mober-bike-0001" no hub "hub-forum"
    E que o administrador já pôs a bicicleta "mober-bike-0001" no estado "<estado anterior>"
    Quando o administrador pede o estado "RETIRADA" para a bicicleta "mober-bike-0001"
    Então a frota responde com o código 200
    E a bicicleta "mober-bike-0001" está "RETIRADA" fora de qualquer hub
    Quando o administrador consulta o hub "hub-forum"
    Então o hub "hub-forum" tem 3 vagas livres

    Exemplos:
      | estado anterior |
      | DISPONIVEL      |
      | MANUTENCAO      |

  @BR-INV-07
  @TEST_SCRUM-90
  Esquema do Cenário: Uma bicicleta retirada nunca mais volta a ser usada
    Dado que existe o hub "hub-forum" com a capacidade 3
    E que existe a bicicleta "mober-bike-0001" no hub "hub-forum"
    E que o administrador já pôs a bicicleta "mober-bike-0001" no estado "RETIRADA"
    Quando o administrador pede o estado "<pedido>" para a bicicleta "mober-bike-0001" no hub "hub-forum"
    Então a frota responde com o código 409
    Quando o administrador consulta a bicicleta "mober-bike-0001"
    Então a bicicleta "mober-bike-0001" está "RETIRADA" fora de qualquer hub

    Exemplos:
      | pedido     |
      | DISPONIVEL |
      | MANUTENCAO |
      | RETIRADA   |

  # Desativar uma bicicleta em uso ou com suspeita de avaria é a recolha pelo operador (Épico 7),
  # que fecha o período de uso; o pedido administrativo não o faz.
  @BR-INV-05 @BR-INV-07
  @TEST_SCRUM-99
  Esquema do Cenário: Uma bicicleta reservada, em uso ou com suspeita de avaria não é retirada nem desativada
    Dado que existe o hub "hub-forum" com a capacidade 3
    E que existe a bicicleta "mober-bike-0001" no hub "hub-forum"
    E que a bicicleta "mober-bike-0001" está no estado "<estado>"
    Quando o administrador pede o estado "<pedido>" para a bicicleta "mober-bike-0001"
    Então a frota responde com o código 409
    E a resposta da frota explica que "<motivo>"
    Quando o administrador consulta a bicicleta "mober-bike-0001"
    Então a bicicleta "mober-bike-0001" tem o estado "<estado>"

    Exemplos:
      | estado          | pedido     | motivo                             |
      | RESERVADA       | RETIRADA   | Transição não permitida            |
      | RESERVADA       | MANUTENCAO | Transição não permitida            |
      | EM_USO          | RETIRADA   | Transição não permitida            |
      | EM_USO          | MANUTENCAO | recolha confirmada pelo operador   |
      | SUSPEITA_AVARIA | RETIRADA   | Transição não permitida            |
      | SUSPEITA_AVARIA | MANUTENCAO | recolha confirmada pelo operador   |

  @BR-INV-10
  @TEST_SCRUM-83
  Esquema do Cenário: O administrador não pode pedir estados dos fluxos de reserva, viagem e avaria
    Dado que existe o hub "hub-forum" com a capacidade 3
    E que existe a bicicleta "mober-bike-0001" no hub "hub-forum"
    Quando o administrador pede o estado "<pedido>" para a bicicleta "mober-bike-0001"
    Então a frota responde com o código 400
    Quando o administrador consulta a bicicleta "mober-bike-0001"
    Então a bicicleta "mober-bike-0001" está "DISPONIVEL" no hub "hub-forum"

    Exemplos:
      | pedido          |
      | RESERVADA       |
      | EM_USO          |
      | SUSPEITA_AVARIA |

  # --------------------------------------------------------------------------- Consulta e permissões

  @TEST_SCRUM-85
  Cenário: A lista de bicicletas pode ser filtrada por estado
    Dado que existe o hub "hub-forum" com a capacidade 3
    E que existe a bicicleta "mober-bike-0001" no hub "hub-forum"
    E que existe a bicicleta "mober-bike-0002" no hub "hub-forum"
    E que o administrador já pôs a bicicleta "mober-bike-0002" no estado "MANUTENCAO"
    Quando o administrador lista as bicicletas no estado "MANUTENCAO"
    Então a frota responde com o código 200
    E a lista contém apenas a bicicleta "mober-bike-0002"

  @BR-INV-09
  @TEST_SCRUM-92
  Esquema do Cenário: Quem não é administrador não cria hubs
    Dado que existe o utilizador "<email>" com o role "<role>" e sessão iniciada
    Quando "<email>" tenta criar o hub "hub-novo"
    Então a frota responde com o código 403
    Quando o administrador lista os hubs
    Então a lista de hubs está vazia

    Exemplos:
      | email             | role     |
      | andre@mober.test  | COURIER  |
      | carlos@mober.test | OPERATOR |

  @BR-INV-09
  @TEST_SCRUM-88
  Esquema do Cenário: Quem não é administrador não regista bicicletas
    Dado que existe o hub "hub-forum" com a capacidade 3
    E que existe o utilizador "<email>" com o role "<role>" e sessão iniciada
    Quando "<email>" tenta registar a bicicleta "mober-bike-0099" no hub "hub-forum"
    Então a frota responde com o código 403
    Quando o administrador consulta o hub "hub-forum"
    Então o hub "hub-forum" tem 3 vagas livres

    Exemplos:
      | email             | role     |
      | andre@mober.test  | COURIER  |
      | carlos@mober.test | OPERATOR |

  @BR-INV-09
  @TEST_SCRUM-97
  Esquema do Cenário: Quem não é administrador não altera o estado de uma bicicleta
    Dado que existe o hub "hub-forum" com a capacidade 3
    E que existe a bicicleta "mober-bike-0001" no hub "hub-forum"
    E que existe o utilizador "<email>" com o role "<role>" e sessão iniciada
    Quando "<email>" tenta pedir o estado "<pedido>" para a bicicleta "mober-bike-0001"
    Então a frota responde com o código 403
    Quando o administrador consulta a bicicleta "mober-bike-0001"
    Então a bicicleta "mober-bike-0001" está "DISPONIVEL" no hub "hub-forum"

    Exemplos:
      | email             | role     | pedido     |
      | andre@mober.test  | COURIER  | RETIRADA   |
      | andre@mober.test  | COURIER  | MANUTENCAO |
      | carlos@mober.test | OPERATOR | RETIRADA   |
      | carlos@mober.test | OPERATOR | MANUTENCAO |

  @BR-INV-09
  @TEST_SCRUM-93
  Esquema do Cenário: O operador consulta a frota mas o estafeta não
    Dado que existe o hub "hub-forum" com a capacidade 3
    E que existe o utilizador "<email>" com o role "<role>" e sessão iniciada
    Quando "<email>" consulta os hubs
    Então a frota responde com o código <código>
    Quando "<email>" consulta as bicicletas
    Então a frota responde com o código <código>

    Exemplos:
      | email             | role     | código |
      | carlos@mober.test | OPERATOR | 200    |
      | andre@mober.test  | COURIER  | 403    |

  @BR-INV-09
  @TEST_SCRUM-82
  Cenário: Sem sessão iniciada a frota não é acessível
    Quando alguém sem sessão consulta os hubs
    Então a frota responde com o código 401
