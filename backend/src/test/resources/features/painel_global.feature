# language: pt
@REQ_SCRUM-122
Funcionalidade: Painel global de frota e saúde da plataforma (US-ADM-05)
  Como administrador da Mober
  Quero monitorizar num painel global a disponibilidade da frota e a saúde técnica da plataforma
  Para detetar falhas de sistema ou de telemetria rapidamente

  Contexto:
    Dado que o administrador da frota tem sessão iniciada
    E que existe o hub "hub-forum" com a capacidade 10
    E que existe a bicicleta "bike-1" no hub "hub-forum"
    E que existe a bicicleta "bike-2" no hub "hub-forum"
    E que existe a bicicleta "bike-3" no hub "hub-forum"
    E que existe a bicicleta "bike-4" no hub "hub-forum"
    E que existe a bicicleta "bike-5" no hub "hub-forum"

  @BR-DASH-01 @BR-DASH-02
  Cenário: As bicicletas retiradas aparecem no painel mas não contam para a disponibilidade
    Dado que a bicicleta "bike-4" está no estado "MANUTENCAO"
    E que a bicicleta "bike-5" está no estado "RETIRADA"
    Quando o administrador consulta o painel global
    Então o painel mostra 3 bicicletas no estado "DISPONIVEL"
    E o painel mostra 1 bicicleta no estado "MANUTENCAO"
    E o painel mostra 1 bicicleta no estado "RETIRADA"
    E o painel mostra 0 bicicletas no estado "EM_USO"
    E a frota ativa tem 4 bicicletas com 75 % de disponibilidade

  @BR-DASH-06
  Cenário: A taxa de resolução conta os tickets concluídos desde sempre
    Dado que existe um ticket "AVARIA" aberto para a bicicleta "bike-1"
    E que a bicicleta "bike-2" tem um ticket concluído
    E que a bicicleta "bike-3" tem um ticket concluído
    E que a bicicleta "bike-4" tem um ticket concluído
    Quando o administrador consulta o painel global
    Então o painel mostra 3 de 4 tickets concluídos, uma taxa de resolução de 75 %

  @BR-DASH-03 @BR-DASH-05
  Cenário: Sem broker configurado a telemetria está em falha e as bicicletas sem leituras estão sem sinal
    Dado que existe o utilizador "carlos@mober.test" com o role "OPERATOR" e sessão iniciada
    E "carlos@mober.test" regista 90 % de bateria na bicicleta "bike-1"
    Quando o administrador consulta o painel global
    Então a base de dados está "UP" e o broker MQTT está "DESATIVADO"
    E a telemetria está "FALHA" com 4 bicicletas sem sinal