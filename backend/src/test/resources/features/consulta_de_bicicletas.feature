# language: pt
@REQ_SCRUM-37
Funcionalidade: Consultar bicicletas elegíveis num posto
  Como estafeta
  Quero consultar as bicicletas elegíveis em cada posto
  Para escolher uma bicicleta com autonomia suficiente

  Contexto:
    Dado que o mínimo de bateria configurado é 75%
    E que existe um posto ativo chamado "Central"

  Esquema do Cenário: O mínimo de bateria é inclusivo
    Dado que o posto "Central" tem uma bicicleta disponível sem impedimento e com bateria de <bateria>%
    Quando consulto as bicicletas do posto "Central"
    Então o posto apresenta <quantidade> bicicletas elegíveis

    Exemplos:
      | bateria | quantidade |
      | 74      | 0          |
      | 75      | 1          |
      | 76      | 1          |

  Cenário: Bateria desconhecida não permite atribuição
    Dado que o posto "Central" tem uma bicicleta disponível sem impedimento e com bateria desconhecida
    Quando consulto as bicicletas do posto "Central"
    Então o posto apresenta 0 bicicletas elegíveis

  Esquema do Cenário: Uma bicicleta noutro estado não é elegível
    Dado que o posto "Central" tem uma bicicleta no estado "<estado>" sem impedimento e com bateria de 100%
    Quando consulto as bicicletas do posto "Central"
    Então o posto apresenta 0 bicicletas elegíveis

    Exemplos:
      | estado          |
      | RESERVADA       |

  Esquema do Cenário: Uma bicicleta fora de um posto não está disponível nesse posto
    Dado que existe uma bicicleta no estado "<estado>" e sem posto
    Quando consulto as bicicletas do posto "Central"
    Então o posto apresenta 0 bicicletas elegíveis

    Exemplos:
      | estado     |
      | EM_USO     |
      | SUSPEITA_AVARIA |
      | MANUTENCAO |
      | RETIRADA   |

  Cenário: Uma bicicleta com impedimento por avaria não é elegível
    Dado que o posto "Central" tem uma bicicleta disponível com impedimento por avaria e bateria de 100%
    Quando consulto as bicicletas do posto "Central"
    Então o posto apresenta 0 bicicletas elegíveis

  Cenário: Uma bicicleta sem posto não conta para um posto
    Dado que existe uma bicicleta disponível sem impedimento, com bateria de 100% e sem posto
    Quando consulto as bicicletas do posto "Central"
    Então o posto apresenta 0 bicicletas elegíveis

  Cenário: Uma bicicleta num posto inativo não é elegível
    Dado que existe um posto inativo chamado "Norte" com uma bicicleta disponível sem impedimento e bateria de 100%
    Quando consulto as bicicletas do posto "Central"
    Então o posto "Norte" não aparece na consulta

  Cenário: Um posto sem bicicletas continua a apresentar zero disponíveis
    Quando consulto as bicicletas do posto "Central"
    Então o posto apresenta 0 bicicletas elegíveis

  Cenário: A lista e a contagem refletem apenas bicicletas elegíveis
    Dado que o posto "Central" tem uma bicicleta disponível sem impedimento e com bateria de 75%
    E que o posto "Central" tem uma bicicleta disponível sem impedimento e com bateria de 74%
    Quando consulto as bicicletas do posto "Central"
    Então o posto apresenta 1 bicicleta elegível
    E a lista de bicicletas elegíveis apresenta a bateria de 75%
