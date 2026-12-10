# language: pt
@REQ_SCRUM-115
Funcionalidade: Encontrar bicicletas elegíveis para troca
  Como estafeta
  Quero consultar postos com bicicletas elegíveis
  Para encontrar uma substituta carregada

  @TEST_SCRUM-207
  Cenário: A pesquisa de substitutas aplica o limite de bateria inclusivo
    Dado que existem bicicletas para troca com baterias de 74 e 75 por cento
    Quando o estafeta consulta os postos com bicicletas para troca
    Então a pesquisa de troca apresenta apenas a bicicleta com 75 por cento

  @TEST_SCRUM-208
  Cenário: A pesquisa não apresenta bicicletas avariadas nem postos inativos
    Dado que existem bicicletas para troca num posto inativo e com impedimento por avaria
    Quando o estafeta consulta os postos com bicicletas para troca
    Então a pesquisa de troca não apresenta esses postos
