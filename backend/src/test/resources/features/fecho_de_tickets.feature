# language: pt
@REQ_SCRUM-119
Funcionalidade: Registar a reparação e fechar o ticket (US-OP-02)
  Como operador de terreno
  Quero registar a reparação de uma bicicleta e fechar o ticket de manutenção que assumi
  Para a voltar a disponibilizar aos estafetas dentro do SLA

  Contexto:
    Dado que o administrador da frota tem sessão iniciada
    E que existe o utilizador "carlos@mober.test" com o role "OPERATOR" e sessão iniciada
    E que existe o utilizador "diogo@mober.test" com o role "OPERATOR" e sessão iniciada
    E que existe o utilizador "andre@mober.test" com o role "COURIER" e sessão iniciada
    E que existe o hub "hub-forum" com a capacidade 5
    E que existe a bicicleta "bike-1" no hub "hub-forum"
    E "carlos@mober.test" regista 90 % de bateria na bicicleta "bike-1"

  @TEST_SCRUM-226
  @BR-MAN-13 @BR-MAN-14
  Cenário: O operador fecha o ticket de uma bicicleta parada num hub e ela volta a ser elegível
    Dado que existe um ticket "AVARIA" aberto para a bicicleta "bike-1"
    E o utilizador "carlos@mober.test" assume o ticket "AVARIA" da bicicleta "bike-1"
    Quando o utilizador "carlos@mober.test" fecha o ticket "AVARIA" da bicicleta "bike-1" com as notas "Pastilhas de travão substituídas"
    Então os tickets respondem com o código 200
    E o ticket "AVARIA" da bicicleta "bike-1" está "CONCLUIDO" com as notas "Pastilhas de travão substituídas"
    Quando o administrador consulta a bicicleta "bike-1"
    Então a bicicleta "bike-1" está "DISPONIVEL" no hub "hub-forum"
    E a bicicleta "bike-1" é elegível para reserva

  @TEST_SCRUM-214
  @BR-MAN-14
  Cenário: Uma bicicleta reportada por um estafeta é recolhida e volta ao hub indicado
    Dado que "andre@mober.test" está em viagem com a bicicleta "bike-1"
    E "andre@mober.test" reporta a avaria "Corrente partida" sem localização
    E o utilizador "carlos@mober.test" assume o ticket "AVARIA" da bicicleta "bike-1"
    Quando o utilizador "carlos@mober.test" fecha o ticket "AVARIA" da bicicleta "bike-1" com as notas "Corrente substituída" e o hub "hub-forum"
    Então os tickets respondem com o código 200
    Quando o administrador consulta a bicicleta "bike-1"
    Então a bicicleta "bike-1" está "DISPONIVEL" no hub "hub-forum"
    E a bicicleta "bike-1" é elegível para reserva

  @TEST_SCRUM-220
  @BR-MAN-14
  Cenário: Uma bicicleta em manutenção volta ao hub indicado
    Dado que o administrador já pôs a bicicleta "bike-1" no estado "MANUTENCAO"
    E que existe um ticket "AVARIA" aberto para a bicicleta "bike-1"
    E o utilizador "carlos@mober.test" assume o ticket "AVARIA" da bicicleta "bike-1"
    Quando o utilizador "carlos@mober.test" fecha o ticket "AVARIA" da bicicleta "bike-1" com as notas "Pneu trocado" e o hub "hub-forum"
    Então os tickets respondem com o código 200
    Quando o administrador consulta a bicicleta "bike-1"
    Então a bicicleta "bike-1" está "DISPONIVEL" no hub "hub-forum"

  @TEST_SCRUM-221
  @BR-MAN-14
  Cenário: Fechar uma revisão preventiva não mexe numa bicicleta que já está num hub
    Dado que existe um ticket "REVISAO_PREVENTIVA" aberto para a bicicleta "bike-1"
    E o utilizador "carlos@mober.test" assume o ticket "REVISAO_PREVENTIVA" da bicicleta "bike-1"
    Quando o utilizador "carlos@mober.test" fecha o ticket "REVISAO_PREVENTIVA" da bicicleta "bike-1" com as notas "Revisão dos 1000 km feita"
    Então os tickets respondem com o código 200
    Quando o administrador consulta a bicicleta "bike-1"
    Então a bicicleta "bike-1" está "DISPONIVEL" no hub "hub-forum"
    E a bicicleta "bike-1" é elegível para reserva

  @TEST_SCRUM-216
  @BR-MAN-15
  Cenário: Com outra avaria por resolver, a bicicleta só volta ao serviço quando a última é fechada
    Dado que existe um ticket "AVARIA" aberto para a bicicleta "bike-1"
    E que existe um ticket "ACIDENTE" aberto para a bicicleta "bike-1"
    E o utilizador "carlos@mober.test" assume o ticket "AVARIA" da bicicleta "bike-1"
    E o utilizador "carlos@mober.test" assume o ticket "ACIDENTE" da bicicleta "bike-1"
    Quando o utilizador "carlos@mober.test" fecha o ticket "AVARIA" da bicicleta "bike-1" com as notas "Travões afinados"
    Então os tickets respondem com o código 200
    E o ticket "AVARIA" da bicicleta "bike-1" está "CONCLUIDO"
    Quando o administrador consulta a bicicleta "bike-1"
    Então a bicicleta "bike-1" não é elegível para reserva
    Quando o utilizador "carlos@mober.test" fecha o ticket "ACIDENTE" da bicicleta "bike-1" com as notas "Guiador endireitado"
    E o administrador consulta a bicicleta "bike-1"
    Então a bicicleta "bike-1" é elegível para reserva

  @TEST_SCRUM-224
  @BR-MAN-16
  Esquema do Cenário: Um hub de destino inválido não muda nada
    Dado que existe o hub "hub-cheio" com a capacidade 1
    E que existe a bicicleta "bike-2" no hub "hub-cheio"
    E que existe o hub "hub-fechado" com a capacidade 3
    E que o hub "hub-fechado" está inativo
    E que o administrador já pôs a bicicleta "bike-1" no estado "MANUTENCAO"
    E que existe um ticket "AVARIA" aberto para a bicicleta "bike-1"
    E o utilizador "carlos@mober.test" assume o ticket "AVARIA" da bicicleta "bike-1"
    Quando o utilizador "carlos@mober.test" fecha o ticket "AVARIA" da bicicleta "bike-1" com as notas "Pneu trocado" e o hub "<hub>"
    Então os tickets respondem com o código <código>
    E o ticket "AVARIA" da bicicleta "bike-1" está "EM_CURSO" atribuído a "carlos@mober.test"
    Quando o administrador consulta a bicicleta "bike-1"
    Então a bicicleta "bike-1" está "MANUTENCAO" fora de qualquer hub

    Exemplos:
      | hub          | código |
      | hub-fantasma | 404    |
      | hub-cheio    | 409    |
      | hub-fechado  | 409    |

  @TEST_SCRUM-218
  @BR-MAN-16
  Cenário: Uma bicicleta fora de um hub não volta ao serviço sem hub de destino
    Dado que o administrador já pôs a bicicleta "bike-1" no estado "MANUTENCAO"
    E que existe um ticket "AVARIA" aberto para a bicicleta "bike-1"
    E o utilizador "carlos@mober.test" assume o ticket "AVARIA" da bicicleta "bike-1"
    Quando o utilizador "carlos@mober.test" fecha o ticket "AVARIA" da bicicleta "bike-1" com as notas "Pneu trocado"
    Então os tickets respondem com o código 400
    E o ticket "AVARIA" da bicicleta "bike-1" está "EM_CURSO" atribuído a "carlos@mober.test"

  @TEST_SCRUM-217
  @BR-MAN-13
  Esquema do Cenário: As notas da reparação têm entre 1 e 1000 caracteres
    Dado que existe um ticket "AVARIA" aberto para a bicicleta "bike-1"
    E o utilizador "carlos@mober.test" assume o ticket "AVARIA" da bicicleta "bike-1"
    Quando o utilizador "carlos@mober.test" fecha o ticket "AVARIA" da bicicleta "bike-1" com notas de <caracteres> caracteres
    Então os tickets respondem com o código <código>
    E o ticket "AVARIA" da bicicleta "bike-1" está "<estado>"

    Exemplos:
      | caracteres | código | estado    |
      | 0          | 400    | EM_CURSO  |
      | 1          | 200    | CONCLUIDO |
      | 1000       | 200    | CONCLUIDO |
      | 1001       | 400    | EM_CURSO  |

  @TEST_SCRUM-215
  @BR-MAN-13
  Esquema do Cenário: O SLA final depende de o ticket ser fechado antes ou depois do prazo
    Dado que a bicicleta "bike-1" tem um ticket a <minutos> minutos do prazo
    E o utilizador "carlos@mober.test" assume o ticket "AVARIA" da bicicleta "bike-1"
    Quando o utilizador "carlos@mober.test" fecha o ticket "AVARIA" da bicicleta "bike-1" com as notas "Reparada"
    Então os tickets respondem com o código 200
    E o ticket "AVARIA" da bicicleta "bike-1" está "CONCLUIDO" com o SLA "<sla>"

    Exemplos:
      | minutos | sla        |
      | 60      | CUMPRIDO   |
      | -60     | INCUMPRIDO |

  @TEST_SCRUM-219
  @BR-MAN-12
  Cenário: Só o operador responsável fecha o ticket
    Dado que existe um ticket "AVARIA" aberto para a bicicleta "bike-1"
    E o utilizador "carlos@mober.test" assume o ticket "AVARIA" da bicicleta "bike-1"
    Quando o utilizador "diogo@mober.test" fecha o ticket "AVARIA" da bicicleta "bike-1" com as notas "Reparada"
    Então os tickets respondem com o código 409
    E o ticket "AVARIA" da bicicleta "bike-1" está "EM_CURSO" atribuído a "carlos@mober.test"

  @TEST_SCRUM-222
  @BR-MAN-12
  Cenário: Não se fecha um ticket por assumir nem um ticket já concluído
    Dado que existe um ticket "AVARIA" aberto para a bicicleta "bike-1"
    Quando o utilizador "carlos@mober.test" fecha o ticket "AVARIA" da bicicleta "bike-1" com as notas "Reparada"
    Então os tickets respondem com o código 409
    Quando o utilizador "carlos@mober.test" assume o ticket "AVARIA" da bicicleta "bike-1"
    E o utilizador "carlos@mober.test" fecha o ticket "AVARIA" da bicicleta "bike-1" com as notas "Reparada"
    Então os tickets respondem com o código 200
    Quando o utilizador "carlos@mober.test" fecha o ticket "AVARIA" da bicicleta "bike-1" com as notas "Outra vez"
    Então os tickets respondem com o código 409

  @TEST_SCRUM-225
  @BR-MAN-12
  Cenário: Não se fecha um ticket que não existe
    Quando o utilizador "carlos@mober.test" fecha o ticket 99999 com as notas "Reparada"
    Então os tickets respondem com o código 404

  @TEST_SCRUM-223
  @BR-MAN-12
  Cenário: O administrador e o estafeta não fecham tickets
    Dado que existe um ticket "AVARIA" aberto para a bicicleta "bike-1"
    E o utilizador "carlos@mober.test" assume o ticket "AVARIA" da bicicleta "bike-1"
    Quando o utilizador "admin@mober.test" fecha o ticket "AVARIA" da bicicleta "bike-1" com as notas "Reparada"
    Então os tickets respondem com o código 403
    Quando o utilizador "andre@mober.test" fecha o ticket "AVARIA" da bicicleta "bike-1" com as notas "Reparada"
    Então os tickets respondem com o código 403
    E o ticket "AVARIA" da bicicleta "bike-1" está "EM_CURSO" atribuído a "carlos@mober.test"
