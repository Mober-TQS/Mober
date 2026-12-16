# Ciclo de vida da bicicleta

O [diagrama de estados](bike-states.mmd) apresenta as transições operacionais da bicicleta e complementa as regras do [modelo de domínio](../domain/domain-model.md).

## Estados

| Estado | Significado |
| --- | --- |
| `DISPONIVEL` | A bicicleta está operacionalmente disponível; outras condições determinam se pode ser atribuída. |
| `RESERVADA` | Está atribuída a uma reserva ativa. |
| `EM_USO` | Foi levantada e tem um período de uso em curso. |
| `SUSPEITA_AVARIA` | Existe um reporte por analisar; a bicicleta não pode ser atribuída e pode manter um período de uso aberto até à recolha. |
| `MANUTENCAO` | Está fora de circulação para intervenção. |
| `RETIRADA` | Saiu definitivamente da frota operacional; o histórico é preservado. |

## Transições e condições

| Origem → destino | Evento e condições principais |
| --- | --- |
| Registo → `DISPONIVEL` | Uma bicicleta é registada num hub com vaga. A bateria pode ainda ser desconhecida ou insuficiente para atribuição. |
| `DISPONIVEL` → `RESERVADA` | Reserva confirmada, bicicleta num hub ativo, bateria no mínimo definido e sem impedimento por avaria. Respeitam-se os limites de reservas ativas. |
| `RESERVADA` → `DISPONIVEL` | A reserva expira ou é cancelada por uma avaria comunicada pela bicicleta, que fica com impedimento. A elegibilidade para uma nova reserva é avaliada novamente; não resulta apenas deste estado. |
| `DISPONIVEL` → `EM_USO` | Levantamento direto autorizado de bicicleta elegível, com utilização e caução iniciadas conforme as regras do serviço. |
| `RESERVADA` → `EM_USO` | O titular levanta a bicicleta antes de expirar a reserva e o início da utilização ou troca é autorizado. |
| `EM_USO` → `DISPONIVEL` | Devolução normal num hub com vaga, sem impedimento por avaria. O período de uso termina; numa troca, a utilização pode continuar com outra bicicleta. |
| `EM_USO` → `SUSPEITA_AVARIA` | O estafeta reporta a bicicleta que usa; é criado um ticket, o estafeta para e o período mantém-se aberto até à recolha. |
| `SUSPEITA_AVARIA` → `MANUTENCAO` | O operador recolhe a bicicleta, fecha o período aberto, se existir, e inicia a intervenção. Se estava num hub, liberta a vaga quando a remove. |
| `EM_USO` → `MANUTENCAO` | Excecionalmente, o operador confirma a recolha física de uma bicicleta não devolvida e regista-a no ticket de recolha. O período e a utilização são encerrados; a bicicleta segue para inspeção. |
| `DISPONIVEL` → `MANUTENCAO` | O operador inicia uma intervenção preventiva ou corretiva ou recolhe a bicicleta para intervenção. A bicicleta sai do lugar do hub na mesma operação. |
| `MANUTENCAO` → `DISPONIVEL` | O operador confirma a reparação, resolve os impedimentos e coloca a bicicleta num hub com vaga. A bateria pode ainda ser inferior ao mínimo de atribuição. |
| `DISPONIVEL` ou `MANUTENCAO` → `RETIRADA` | O operador retira definitivamente a bicicleta da frota. Se ocupar vaga no hub, essa vaga é libertada na mesma operação. |

Após um reporte, a bicicleta passa primeiro por `SUSPEITA_AVARIA`. A passagem direta de `EM_USO` para `MANUTENCAO` só é permitida quando o operador confirma a recolha física por não devolução e a regista no ticket. As demais transições não são autorizadas por este diagrama. Em particular, para evitar deixar uma reserva ativa ou um período de uso aberto sem tratamento, a retirada direta a partir de `RESERVADA` ou `EM_USO` não está definida: primeiro é necessário resolver a reserva ou recolher e encaminhar a bicicleta.

## Regras que não são estados

> **Implementação atual (SCRUM-117):** a viagem termina logo no reporte; a bicicleta fica em `SUSPEITA_AVARIA` sem viagem aberta até o operador a recolher.
>
> **Avarias da telemetria (SCRUM-300):** uma avaria crítica termina a viagem da mesma forma. Um aviso deixa a viagem acabar e só impede novas reservas. Uma bicicleta parada mantém o estado e fica com o impedimento por avaria. Ver [scrum-300.md](../../scrum-300.md).

- **Elegibilidade:** uma bicicleta só pode ser atribuída se estiver `DISPONIVEL`, num hub ativo, sem impedimento por avaria e com bateria conhecida igual ou superior ao mínimo configurado. `DISPONIVEL` com bateria baixa não implica elegibilidade; não existe estado `A_CARREGAR` no MVP.
- **Bloqueio temporário:** o estado do bloqueio físico é distinto. Um pedido confirmado de bloqueio numa paragem mantém a bicicleta em `EM_USO` e não termina a utilização.
- **Reporte de avaria ou acidente:** o estafeta classifica o reporte como `AVARIA` ou `ACIDENTE`; em ambos os casos é criado um ticket do tipo correspondente e são impedidas novas atribuições. Durante o uso, o estafeta para de utilizar a bicicleta e não a leva ao hub; o operador/técnico confirma a recolha e a transição para `MANUTENCAO`. Até então, fica em `SUSPEITA_AVARIA`, com o período de uso ainda aberto.
- **Não devolução:** o operador pode abrir um ticket de recolha. Até à recolha física confirmada, a bicicleta continua `EM_USO` e o período permanece aberto; abrir um ticket não prova a recuperação.
- **Capacidade:** quando se ocupa ou liberta um lugar, a alteração da bicicleta e da ocupação do hub deve ser atómica; duas devoluções não podem ocupar a mesma última vaga.
- **Concorrência:** confirmação de reserva, expiração, levantamento e devolução devem validar o estado e a titularidade no momento da operação, impedindo atribuições duplicadas.

## Casos úteis para testes

1. Uma bicicleta com 74% permanece `DISPONIVEL`, mas a reserva é recusada; com 75%, pode ser aceite se cumprir as restantes condições.
2. Uma reserva cancelada ou expirada liberta a bicicleta, que regressa a `DISPONIVEL`; a elegibilidade é novamente verificada antes de outra atribuição.
3. Após levantamento, a bicicleta deixa de ocupar um lugar no hub; uma devolução para um hub cheio é recusada sem mudar o estado nem o período.
4. Numa pausa, bloqueio e desbloqueio não terminam a utilização nem alteram `EM_USO`.
5. Um reporte durante o uso muda o estado para `SUSPEITA_AVARIA`, mantendo o período aberto; o estafeta não leva a bicicleta ao hub; a recolha confirmada pelo operador encaminha a bicicleta para manutenção e encerra o período segundo as regras do serviço.
6. Uma bicicleta reparada só volta a `DISPONIVEL` após confirmação do operador e colocação num hub com vaga.
7. Uma bicicleta `RETIRADA` não volta a estar disponível; um período ou ticket histórico mantém a referência à bicicleta.
8. Um ticket de não devolução não altera o estado por si só; após recolha confirmada, o operador fecha o período sem hub de devolução e encaminha a bicicleta para manutenção e inspeção.
