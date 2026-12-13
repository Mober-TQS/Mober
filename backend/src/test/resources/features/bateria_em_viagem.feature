# language: pt
@REQ_SCRUM-114
Funcionalidade: Acompanhar a bateria durante uma viagem
  Como estafeta em viagem
  Quero distinguir a bateria baixa da bateria crítica
  Para poder planear a troca de bicicleta

  Contexto:
    Dado que o administrador da frota tem sessão iniciada
    E que existe o utilizador "andre@mober.test" com o role "COURIER" e sessão iniciada
    E que existe o utilizador "carlos@mober.test" com o role "OPERATOR" e sessão iniciada
    E que existe o hub "hub-forum" com a capacidade 3
    E que existe a bicicleta "bike-1" no hub "hub-forum"
    E "carlos@mober.test" regista 90 % de bateria na bicicleta "bike-1"
    E que "andre@mober.test" está em viagem com a bicicleta "bike-1"
    E que acompanho a viagem de "andre@mober.test" na bicicleta "bike-1"

  @AC1
  @TEST_SCRUM-260
  Esquema do Cenário: O aviso preventivo respeita o valor original da bateria
    Quando a bicicleta em viagem comunica uma carga de "<carga>" por cento
    Então a viagem mantém a bicicleta com o nível de alerta "<nivel>"

    Exemplos:
      | carga  | nivel  |
      | 15.009 | NORMAL |
      | 15     | LOW    |
      | 14.99  | LOW    |

  @AC2
  @TEST_SCRUM-262
  Esquema do Cenário: A viagem permanece ativa no limiar crítico
    Quando a bicicleta em viagem comunica uma carga de "<carga>" por cento
    Então a viagem mantém a bicicleta com o nível de alerta "<nivel>"

    Exemplos:
      | carga | nivel    |
      | 5.009 | LOW      |
      | 5     | CRITICAL |
      | 4.99  | CRITICAL |

  @AC4
  @TEST_SCRUM-259
  Esquema do Cenário: A primeira leitura abaixo do limiar atualiza o alerta
    Dado a bicicleta em viagem comunica uma carga de "<anterior>" por cento
    Quando a bicicleta em viagem comunica uma carga de "<atual>" por cento
    Então a viagem mantém a bicicleta com o nível de alerta "<nivel>"

    Exemplos:
      | anterior | atual | nivel    |
      | 17       | 13    | LOW      |
      | 8        | 3     | CRITICAL |
      | 20       | 4     | CRITICAL |

  @AC5
  @TEST_SCRUM-261
  Cenário: A retransmissão da última leitura não volta a atualizar a viagem
    Dado a bicicleta em viagem comunica uma carga de "5" por cento
    Quando a última leitura da bicicleta em viagem é retransmitida
    Então a viagem conserva a carga e o instante da leitura aceite
