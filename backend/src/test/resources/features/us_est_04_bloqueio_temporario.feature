# language: pt
@REQ_SCRUM-113
Funcionalidade: Bloqueio temporário do veículo em paragens curtas
  Como estafeta em viagem
  Quero poder bloquear e desbloquear temporariamente a bicicleta durante paragens curtas
  Para proteger o veículo sem terminar a minha viagem ativa

  Contexto:
    Dado que o administrador da frota tem sessão iniciada
    E que existe o utilizador "andre@mober.test" com o role "COURIER" e sessão iniciada
    E que existe o utilizador "carlos@mober.test" com o role "OPERATOR" e sessão iniciada
    E que existe o hub "hub-forum" com a capacidade 3
    E que existe a bicicleta "bike-1" no hub "hub-forum"
    E "carlos@mober.test" regista 90 % de bateria na bicicleta "bike-1"

  @TEST_SCRUM-349
  @AC1
  Cenário: Bloquear temporariamente mantém a viagem ativa e a bicicleta em uso
    Dado que "andre@mober.test" está em viagem com a bicicleta "bike-1"
    Quando "andre@mober.test" bloqueia temporariamente a bicicleta em viagem
    Então a operação de bloqueio responde com o código 200
    E a viagem ativa de "andre@mober.test" mantém a bicicleta "bike-1" em uso com o cadeado "LOCKED"

  @TEST_SCRUM-346
  @AC2
  Cenário: Desbloquear retoma a viagem após paragem curta
    Dado que "andre@mober.test" está em viagem com a bicicleta "bike-1"
    E "andre@mober.test" bloqueia temporariamente a bicicleta em viagem
    Quando "andre@mober.test" desbloqueia a bicicleta em viagem
    Então a operação de bloqueio responde com o código 200
    E a viagem ativa de "andre@mober.test" mantém a bicicleta "bike-1" em uso com o cadeado "UNLOCKED"

  @TEST_SCRUM-348
  @AC3
  Cenário: Rejeitar desbloqueio quando a bateria é crítica
    Dado que "andre@mober.test" está em viagem com a bicicleta "bike-1"
    E que acompanho a viagem de "andre@mober.test" na bicicleta "bike-1"
    E "andre@mober.test" bloqueia temporariamente a bicicleta em viagem
    E a bicicleta em viagem comunica uma carga de "5" por cento
    Quando "andre@mober.test" desbloqueia a bicicleta em viagem
    Então o desbloqueio é recusado por bateria crítica
    E a viagem ativa de "andre@mober.test" mantém a bicicleta "bike-1" em uso com o cadeado "LOCKED"

  @TEST_SCRUM-350
  @AC4
  Cenário: Erro ao bloquear ou desbloquear sem viagem ativa
    Quando "andre@mober.test" bloqueia temporariamente a bicicleta em viagem
    Então a operação de bloqueio falha com o código 404 e erro "ACTIVE_RIDE_NOT_FOUND"
    Quando "andre@mober.test" desbloqueia a bicicleta em viagem
    Então a operação de bloqueio falha com o código 404 e erro "ACTIVE_RIDE_NOT_FOUND"

  @TEST_SCRUM-347
  @AC5
  Cenário: Bloquear e desbloquear repetidamente é idempotente
    Dado que "andre@mober.test" está em viagem com a bicicleta "bike-1"
    Quando "andre@mober.test" bloqueia temporariamente a bicicleta em viagem
    Então a operação de bloqueio responde com o código 200
    Quando "andre@mober.test" bloqueia temporariamente a bicicleta em viagem
    Então a operação de bloqueio responde com o código 200
    E a viagem ativa de "andre@mober.test" mantém a bicicleta "bike-1" em uso com o cadeado "LOCKED"
    Quando "andre@mober.test" desbloqueia a bicicleta em viagem
    Então a operação de bloqueio responde com o código 200
    Quando "andre@mober.test" desbloqueia a bicicleta em viagem
    Então a operação de bloqueio responde com o código 200
    E a viagem ativa de "andre@mober.test" mantém a bicicleta "bike-1" em uso com o cadeado "UNLOCKED"
