# Modelo de domínio do Möber

Este documento descreve o [modelo de domínio](modelo-conceptual.png), os conceitos e as regras de negócio do Möber. Complementa o [modelo relacional](../erd/erd.md) e o [ciclo de vida da bicicleta](../bike-states/bike-states.md).

Este modelo é uma proposta técnica para o MVP. Os limiares e os valores monetários apresentados como configuração inicial devem ser validados antes da implementação e podem ser ajustados.

Na notação do diagrama, `1` significa exatamente um, `0..1` zero ou um e `0..*` zero ou vários. Uma relação histórica com vários registos não permite necessariamente várias operações simultâneas.

## 1. Utilizador

Representa uma pessoa com conta, identificada por nome, email, papel e estado. O email é obrigatório, válido e único, independentemente de maiúsculas e minúsculas.

### Papel e permissões

Cada conta tem exatamente um papel:

- `ESTAFETA`: consulta hubs e bicicletas, reserva, levanta, utiliza, devolve e reporta avarias nas bicicletas que usa; consulta os próprios pagamentos e histórico.
- `OPERADOR/TÉCNICO`: acompanha a frota e os hubs, gere e assume tickets, regista intervenções, recolhas e movimentações de bicicletas.
- `ADMIN`: gere contas e papéis, configura regras do serviço e tem também acesso às funções operacionais.

O backend verifica permissões em cada operação. Um utilizador não pode consultar ou alterar reservas, utilizações e pagamentos de outro estafeta, exceto quando o papel operacional ou administrativo o autoriza.

O serviço disponibiliza bicicletas diretamente aos estafetas; o MVP não modela um cliente institucional.

### Estado da conta

- `ATIVA`: permite autenticação e operações autorizadas para o papel.
- `SUSPENSA`: permite autenticação, consulta da situação, histórico e pagamentos próprios, e pagamento de valores pendentes. Impede iniciar reservas ou utilizações; pode ter duração determinada ou indeterminada. Não existe estado separado `BLOQUEADA`.
- O administrador pode suspender e reativar contas de estafetas e operadores, mas não contas de outros administradores. O operador pode suspender e reativar contas de estafetas no contexto de bicicletas não devolvidas, mediante registo do motivo.
- A suspensão produz efeito também sobre tokens já emitidos: cada pedido autenticado verifica o estado atual da conta e permite apenas as operações autorizadas a uma conta suspensa. Uma utilização já iniciada permanece registada; o operador trata a devolução e o encerramento, sem fazer desaparecer a dívida ou a caução.

### Relações e limites

Um utilizador pode ter várias reservas, utilizações, reportes e pagamentos ao longo do tempo. Em simultâneo, um estafeta pode ter no máximo **uma utilização ativa, uma bicicleta em uso e uma reserva ativa**. Durante uma troca, pode continuar a usar uma bicicleta enquanto outra está reservada no hub; a substituta ainda não está em uso.

## 2. Hub

Posto fixo de levantamento, devolução e carregamento, com identificador, nome, localização geográfica e capacidade de lugares físicos. O nome é aqui escolhido para distinguir postos e deve ser acrescentado ao diagrama e ao futuro ERD. A capacidade é um número inteiro positivo.

- Um hub acolhe zero ou várias bicicletas. Uma bicicleta tem zero ou um hub atual: pode estar em viagem ou fora de um lugar de hub.
- A bicicleta reservada permanece no hub e continua a ocupar o seu lugar até ao levantamento. Ao ser levantada, deixa de estar associada ao hub atual; ao ser devolvida, associa-se ao hub de destino.
- A devolução pode ocorrer noutro hub do serviço. Para o MVP existe uma única zona operacional: qualquer hub ativo da rede é válido, desde que tenha vaga.
- O hub de levantamento e o de devolução ficam no histórico do período de uso. O destino pode ser diferente do hub atual da bicicleta no futuro.
- `vagas livres = capacidade física - bicicletas fisicamente em lugares do hub`. Uma bicicleta reservada ou com avaria que ainda ocupa um lugar continua a contar.
- O hub cheio não aceita devoluções; a aplicação informa o estafeta e sugere outro com vaga. A utilização continua ativa até à devolução ou ao encerramento excecional pelo operador.
- A verificação de vaga e a atualização do hub e da bicicleta são atómicas. Duas devoluções concorrentes para a última vaga não podem ambas ser aceites.
- Não existe reserva de vagas no MVP. Reservar uma bicicleta não reserva um lugar para a devolver.

### Manutenção, retirada e ocupação

Ao passar para `MANUTENÇÃO` ou `RETIRADA`, a bicicleta deixa de estar associada ao hub atual e deixa de ocupar uma vaga. A alteração de estado e a libertação da vaga ocorrem na mesma operação. Para simplificar o MVP, considera-se que a bicicleta foi removida do lugar nesse momento.

## 3. Bicicleta

Veículo elétrico da frota, com identificador único, estado operacional, nível atual de bateria, quilómetros acumulados e estado atual do bloqueio.

### Estado operacional

- `DISPONÍVEL`: operacionalmente disponível, sujeito às restantes condições de elegibilidade.
- `RESERVADA`: atribuída a uma reserva ativa.
- `EM_USO`: levantada e associada a um período de uso aberto.
- `SUSPEITA_AVARIA`: existe um reporte por analisar; a bicicleta não pode ser atribuída. O período de uso mantém-se aberto até à recolha.
- `MANUTENÇÃO`: retirada de circulação para análise ou intervenção; não pode ser atribuída a um estafeta.
- `RETIRADA`: retirada definitivamente da frota operacional; não pode ser novamente atribuída.

Transições principais: `DISPONÍVEL → RESERVADA → EM_USO`; `DISPONÍVEL → EM_USO` para levantamento direto; `RESERVADA → DISPONÍVEL` por cancelamento ou expiração; `EM_USO → DISPONÍVEL` após devolução sem impedimento; `EM_USO → SUSPEITA_AVARIA` após reporte; `DISPONÍVEL → MANUTENÇÃO` por intervenção do operador e `SUSPEITA_AVARIA → MANUTENÇÃO` após recolha. A passagem direta de `EM_USO` para `MANUTENÇÃO` é permitida apenas após a recolha física confirmada por não devolução e registada num ticket; a retirada segue as transições do diagrama. Depois de reparada, pode voltar a `DISPONÍVEL` se não houver outra avaria que a impeça. `RETIRADA` é definitiva. O backend rejeita transições inválidas; estas regras devem ser detalhadas no diagrama de estados.

Uma bicicleta retirada mantém o registo e as relações com períodos, pagamentos indiretos e tickets históricos: não é eliminada fisicamente da base de dados. Atraso numa utilização, por si só, não significa que foi perdida nem provoca retirada automática.

### Disponibilidade para o estafeta

Uma bicicleta só pode ser reservada ou levantada se estiver em `DISPONÍVEL`, tiver bateria **igual ou superior a 75%**, não tiver impedimento por avaria e estiver num hub. Exemplo: 74% não é elegível; 75% é elegível se cumprir as restantes condições. O mínimo é configurável e 75% é o valor inicial escolhido.

Não existe estado `A_CARREGAR` no MVP. Uma bicicleta `DISPONÍVEL` com bateria insuficiente pode estar a carregar, mas não aparece como disponível para levantamento ou reserva. A app pode mostrar a bateria e indicar que não está elegível.

### Bloqueio e distância

- O estado físico do bloqueio é distinto do estado operacional: uma bicicleta `EM_USO` pode ser bloqueada temporariamente sem terminar a utilização. O estado confirmado vem do simulador; um pedido de bloqueio não prova que foi executado.
- `quilometrosAcumulados` é a distância total percorrida pela bicicleta e apoia manutenção preventiva. É diferente da distância de um período de uso.
- A próxima revisão preventiva é prevista para `quilometrosUltimaRevisao + 1 000 km`. Ao atingir esse valor, o sistema apresenta um aviso ao operador; o ticket de revisão é criado manualmente. Uma secção de próximas revisões pode apresentar bicicletas antes desse limiar, mas a antecedência do aviso ainda tem de ser definida.
- Quando não existe revisão anterior e se conhece que a bicicleta iniciou o serviço aos 0 km, a referência inicial é 0 km. Se a quilometragem ou o histórico anterior forem desconhecidos, a referência fica pendente de confirmação pelo operador; não se presume zero.
- Apenas a conclusão de um ticket `REVISAO_PREVENTIVA` atualiza `quilometrosUltimaRevisao`, usando os quilómetros atuais fiáveis da bicicleta nesse momento. Tickets de acidente, avaria ou recolha não reiniciam o intervalo. Exemplo: revisão concluída aos 1 020 km; próxima aos 2 020 km. Se a quilometragem não for fiável, fica pendente de confirmação e não se inventa um valor.
- A distância é calculada a partir de posições válidas da telemetria; leituras duplicadas não podem ser somadas duas vezes.

### Avarias

O estafeta só pode reportar uma avaria na bicicleta que está a utilizar. O reporte cria um ticket e muda a bicicleta de `EM_USO` para `SUSPEITA_AVARIA`, impedindo novas atribuições. O estafeta para de a utilizar e não a leva ao hub. O período de uso continua aberto até o operador/técnico confirmar a recolha, fechá-lo e colocar a bicicleta em `MANUTENÇÃO`. A plataforma não promete uma substituta no local.

## 4. Reserva

Atribuição temporária de uma bicicleta elegível a um utilizador num hub; regista criação, prazo, estado e finalidade.

- `INICIAL`: reserva para iniciar uma utilização; pode existir sem utilização associada.
- `TROCA`: reserva uma substituta para uma utilização ativa e está associada a essa utilização, mesmo se expirar.
- A reserva é opcional: o estafeta pode levantar diretamente uma bicicleta elegível e não reservada. Pode igualmente fazer uma troca direta no hub se existir uma substituta elegível.
- Cada reserva inicial ou de troca dura **30 minutos**. Uma reserva criada às 10:00 pode ser levantada antes das 10:30; às 10:30 expira se ainda não tiver sido levantada.
- `ATIVA`: dentro do prazo e ainda não cumprida; `LEVANTADA`: cumprida; `CANCELADA`: cancelada; `EXPIRADA`: o prazo terminou sem levantamento.
- É permitida no máximo uma reserva ativa por estafeta e uma reserva ativa por bicicleta. A atribuição e a alteração de estado são atómicas, inclusive perante pedidos simultâneos.
- Não há limiar mínimo ou máximo de bateria da bicicleta em uso para pedir uma troca: o estafeta pode pedi-la por autonomia ou outro motivo. A substituta tem sempre de cumprir a regra de elegibilidade, incluindo bateria igual ou superior a 75%.
- Quando uma utilização termina, a eventual reserva de troca ativa associada é cancelada automaticamente e a substituta é libertada. A reserva de troca não tem taxa nem penalização por cancelamento ou expiração.
- Uma reserva pode originar zero ou um período de uso; um período pode resultar de zero ou uma reserva. A expiração não cria período de uso; o levantamento direto não exige reserva.

## 5. Utilização

Representa o serviço contínuo de um estafeta desde o primeiro levantamento até ao encerramento. Tem início, fim e estado:

- `ATIVA`: o serviço está em curso, incluindo pausas e trocas.
- `CONCLUÍDA`: a última bicicleta foi devolvida ou a recolha excecional foi confirmada pelo operador, e o serviço terminou. O estado do pagamento é acompanhado separadamente.

Cada utilização pertence a um utilizador e compreende um ou vários períodos de uso históricos. O fim fica vazio enquanto está ativa. Só existe um período de uso aberto por utilização; excecionalmente, após a recolha por avaria e antes da substituição, pode estar ativa sem período aberto nem bicicleta atribuída. Uma troca fecha o período da bicicleta anterior e inicia o da substituta, mantendo a mesma utilização, caução e preço por quilómetro.

### Distância e preço numa troca

O preço por quilómetro e a caução ficam fixos ao reservar ou, sem reserva, ao pedir o levantamento, e o preço é guardado na utilização. Se o administrador alterar os valores depois disso, mantêm-se os aceites até ao encerramento. Uma troca não inicia uma nova tarifa nem uma nova caução.

Cada período regista separadamente a distância percorrida na respetiva bicicleta. Para calcular o custo da utilização, somam-se as distâncias de todos os seus períodos e multiplica-se o total pelo preço guardado na utilização, arredondando apenas o resultado ao cêntimo. As distâncias anteriores não são apagadas nem reiniciadas na troca. Os quilómetros acumulados de cada bicicleta são mantidos separadamente para a manutenção.

Exemplo sem atraso: na mesma utilização, o estafeta percorre 10 km na bicicleta A e 5 km na substituta B. A utilização conserva os dois períodos e soma 15 km; com o preço inicial de 0,07 €/km, o custo da distância é 1,05 €. Se A for recolhida por avaria às 12:00 e B levantada às 12:20, entre esses instantes a utilização permanece ativa sem bicicleta atribuída. A eventual taxa de reserva inicial e a caução seguem as regras da secção Pagamento.

A duração máxima é **10 horas** desde o primeiro levantamento. Trocas, paragens e esperas por recolha ou substituição não reiniciam nem suspendem o prazo. Até às 10 horas inclusive não há sobretaxa; a eventual isenção segue as regras de Pagamento.

### Avaria: terminar ou continuar a utilização

> **Implementação atual (SCRUM-117):** o reporte termina logo a viagem; não há recolha a aguardar nem janela de 30 minutos para continuar com outra bicicleta. Desde a SCRUM-300, essa viagem não é cobrada, a caução é libertada e a taxa de reserva é devolvida; uma avaria crítica comunicada pela bicicleta tem o mesmo efeito.

Ao reportar uma avaria ou acidente é criado um ticket associado ao período e à bicicleta. A bicicleta não pode continuar a ser usada. Quando o técnico confirma a recolha, o período da bicicleta é fechado e começa um prazo de **30 minutos** para o estafeta terminar a utilização, levantar diretamente uma substituta ou reservar uma substituta. A utilização pode permanecer ativa sem bicicleta nem período de uso aberto durante essa espera.

- **Terminar:** o estafeta pode terminar a utilização após a recolha e inicia-se o acerto financeiro.
- **Levantamento direto:** se uma bicicleta elegível for levantada antes de terminar o prazo de decisão, começa um novo período da mesma utilização.
- **Reserva de troca:** se uma reserva de troca estiver ativa aquando da recolha ou for criada antes do fim do prazo de decisão, mantém-se o seu próprio prazo de 30 minutos, contado desde a criação. A utilização continua ativa até ao levantamento ou à expiração da reserva. O levantamento inicia um novo período. Se a reserva expirar ou for cancelada sem levantamento, a utilização termina e segue para acerto.
- **Sem escolha:** se não houver reserva ativa nem levantamento quando terminar o prazo de decisão, a utilização termina automaticamente nesse prazo. Se houver reserva ativa, o seu próprio prazo prevalece. À hora exata do limite, uma nova reserva ou levantamento já não é aceite; validações e encerramento devem ser atómicos.

Exemplo: recolha às 14:00, prazo de decisão até às 14:30. Uma reserva criada às 14:25 expira às 14:55; levantada antes das 14:55, permite continuar. Sem levantamento, a utilização termina às 14:55. A expiração e o encerramento são idempotentes e registam o instante efetivo do limite, mesmo que uma tarefa de processamento execute mais tarde.

### Atraso e devolução

No início, o sistema guarda o prazo de devolução aplicado: `prazo_devolucao_em = inicio_em + 10 horas`. Guarda também a tarifa de atraso aplicável. Alterações posteriores à configuração não modificam o prazo nem a tarifa dessa utilização.

Enquanto estiver ativa, a utilização fica atrasada quando a hora atual ultrapassa o prazo de devolução guardado. Ao terminar, o atraso histórico compara `fim_em` com esse prazo. À hora exata do prazo ainda não existe atraso. Não é necessário um estado adicional: a utilização continua `ATIVA` e a bicicleta continua `EM_USO`, salvo uma transição por outro motivo, como um reporte de avaria.

Na devolução normal, o sistema verifica a existência de vaga e regista, de forma consistente, o hub de devolução, o fim do período, o fim da utilização e a alteração de estado da bicicleta. O pagamento é tratado separadamente: uma falha financeira não desfaz uma devolução já confirmada. Numa recolha por avaria, o operador confirma a recolha e o período termina sem hub de devolução; a utilização só termina se o estafeta não prosseguir com uma substituta.

A sobretaxa é apurada a partir do tempo decorrido até ao fim da utilização, da tarifa guardada e de eventual isenção autorizada. O valor calculado antes da isenção fica registado no encerramento financeiro; a isenção e o seu motivo são registados separadamente. Se ainda faltar apurar uma distância, o pagamento final fica pendente de apuramento, sem inventar valores.

Exemplo: utilização iniciada às 09:00, com prazo às 19:00, terminada às 19:30. O atraso é de 30 minutos e a sobretaxa calculada é 2 €; se houver isenção total autorizada, a sobretaxa efetivamente incluída na cobrança é 0 €. A caução mantém-se autorizada no simulador até à resolução financeira.

O atraso, por si só, não suspende automaticamente a conta nem declara abandono ou perda. Ao atingir 12 horas de atraso face ao prazo efetivo, o sistema destaca a utilização ao operador para análise; esse alerta não confirma abandono e não inicia automaticamente uma recolha nem captura a caução. Se a bicicleta continuar por devolver, o operador acompanha o caso e pode suspender a conta do estafeta, registando o motivo. Pode abrir um ticket de tipo `RECOLHA_NAO_DEVOLVIDA`, associado à bicicleta e ao período em uso, para registar as tentativas de contacto e organizar a recolha. Enquanto não houver recolha física confirmada, a bicicleta mantém-se `EM_USO` e a utilização e o período continuam abertos. A caução mantém-se autorizada no simulador enquanto a situação é analisada.

Após confirmar a recolha física por não devolução ou abandono, o operador regista no ticket a data, o local, o responsável e o motivo. O período termina sem hub de devolução, a utilização é encerrada e a bicicleta passa para `MANUTENÇÃO` para inspeção. Nessa situação, a caução é capturada no simulador e não é devolvida; o resultado fica registado como operação financeira. O pagamento é tratado separadamente; se não existir distância fiável, o valor fica pendente de apuramento. Se estiver em condições, o operador coloca a bicicleta num hub com vaga e regressa-a a `DISPONÍVEL`; caso contrário, trata a intervenção no ticket.

Se concluir que a bicicleta foi perdida, o operador confirma manualmente a perda e regista a data, a sua identidade e o motivo. Nessa situação, o valor da caução é capturado no simulador e não é devolvido; o resultado da operação é registado. Não há prazo automático para declarar a perda. A retenção não determina automaticamente outras cobranças nem apaga a dívida existente. Após a resolução, o operador pode reativar a conta. A caução capturada não é devolvida pela mera recuperação da bicicleta após recolha por não devolução ou abandono. O procedimento de encerramento da utilização sem recuperação física e o eventual tratamento de recuperação posterior ainda devem ser definidos; não se regista uma devolução que não ocorreu.

## 6. Período de Uso

Representa o uso de uma bicicleta específica dentro de uma utilização; regista início, fim, distância e hub de levantamento.

- Cada período pertence a uma utilização e corresponde a uma bicicleta; uma bicicleta pode ter vários períodos ao longo do tempo.
- No fluxo normal, o período tem hub de levantamento e termina quando o estafeta devolve a bicicleta no hub, que fica registado como hub de devolução. Enquanto está aberto, o fim e o hub de devolução estão vazios.
- Após um reporte de avaria ou acidente durante o uso, o operador/técnico confirma manualmente a recolha e nesse momento fecha o período sem hub de devolução; o estafeta não leva a bicicleta ao hub. O responsável, o local e a hora da recolha ficam no ticket. A utilização pode terminar ou manter-se ativa para levantar uma substituta, que inicia outro período.
- Um período concluído pode não ter hub de devolução quando existe recolha física confirmada pelo operador num ticket associado ao mesmo período e bicicleta, incluindo recolha por avaria ou por não devolução.
- A distância dos períodos contribui para o custo da utilização e para os quilómetros acumulados da respetiva bicicleta. Leituras inválidas ou duplicadas não podem produzir incrementos duplicados.

## 7. Leitura de Telemetria

Observação de uma bicicleta num instante: bateria, posição ou hub e estado de bloqueio. Uma bicicleta pode produzir muitas leituras; cada leitura pertence a uma bicicleta.

- O backend mantém as leituras aceites durante a duração do projeto e atualiza o último estado conhecido da bicicleta. O valor atual serve a consulta corrente; as leituras conservam o histórico necessário para o cálculo da distância e diagnóstico.
- O simulador fornece bateria, posição ou hub, bloqueio e avarias; o contrato consultado não fornece um contador de quilómetros. A distância é calculada pelo backend a partir de posições GPS sucessivas válidas durante o período em uso. Sem posições suficientes, a distância fica pendente de análise do operador em vez de ser inventada.
- O identificador da mensagem evita processar a mesma leitura duas vezes. Uma leitura com instante anterior ao último estado aceite não o substitui; é guardada no histórico sem recalcular automaticamente distâncias já fechadas. Leituras fora de ordem podem exigir correção manual antes do fecho financeiro.
- Ao atingir ou ficar abaixo de **15%**, é apresentado um aviso de bateria baixa durante a utilização. A troca pode ser pedida antes desse limiar. A assistência elétrica é desligada aos **5% ou menos**, preservando serviços essenciais conforme o simulador; se a plataforma receber valores que saltem um limiar, aplica a regra ao primeiro valor abaixo dele.


## 8. Reporte de Avaria

> **Implementação atual (SCRUM-117):** a viagem termina no momento do reporte (não fica aberta até à recolha), não há a janela de 30 minutos para troca e o reporte é sempre do tipo `AVARIA`, sem imagem.

Comunicação de um problema sobre uma bicicleta, com tipo obrigatório, instante, descrição obrigatória e imagem opcional. O estafeta escolhe `AVARIA` (por exemplo, travão deixa de funcionar) ou `ACIDENTE` (por exemplo, queda).

- O estafeta reporta apenas a bicicleta do seu período de uso aberto. O operador pode criar um ticket de manutenção diretamente para um problema identificado na frota, sem criar um reporte. Cada reporte refere-se a uma bicicleta e ao utilizador que o submeteu.
- Cada reporte cria exatamente um ticket de manutenção aberto com o tipo escolhido (`AVARIA` ou `ACIDENTE`) e impede imediatamente novas reservas ou levantamentos. O operador pode corrigir a classificação do ticket após análise; o tipo inicialmente submetido no reporte mantém-se para histórico. A bicicleta passa de `EM_USO` para `SUSPEITA_AVARIA` em ambos os casos.
- Para evitar duplicação, só pode existir um reporte aberto por bicicleta. Se houver outro sintoma, é acrescentado ao reporte ou ticket existente. Depois de concluído, um novo problema pode originar outro reporte.
- Após um reporte durante o uso, o estafeta para de usar a bicicleta e não a leva ao hub. O operador/técnico organiza e confirma a recolha, usando a última localização conhecida como referência; esta pode estar desatualizada.
- Após um reporte, a bicicleta continua impedida de atribuição até o operador concluir o ticket, verificar que está segura e resolver eventuais outros impedimentos.

## 9. Ticket de Manutenção

Trabalho de análise, intervenção ou recolha numa bicicleta, com tipo, instante, estado, prazo de resolução (`prazoSLA` no diagrama) e descrição. Os tipos são `AVARIA`, `ACIDENTE`, `REVISAO_PREVENTIVA` e `RECOLHA_NAO_DEVOLVIDA`.

- `ABERTO`: pendente, podendo ainda estar sem responsável; `EM_CURSO`: assumido e em intervenção; `CONCLUÍDO`: intervenção terminada e registada.
- Cada ticket refere-se a uma bicicleta e tem zero ou um operador responsável. O reporte cria automaticamente um ticket `ABERTO` sem responsável; um operador vê-o e atribui-o a si próprio, passando o ticket a `EM_CURSO`. Um ticket `EM_CURSO` tem obrigatoriamente um responsável. Apenas operador/técnico ou administrador pode criá-lo manualmente, assumi-lo e concluí-lo.
- Um reporte cria exatamente um ticket `AVARIA` ou `ACIDENTE` automaticamente, conforme a classificação submetida. Um operador pode criar tickets `REVISAO_PREVENTIVA` ou `RECOLHA_NAO_DEVOLVIDA` sem reporte. No último caso, o período de uso é obrigatório e deve corresponder à bicicleta; o ticket regista os contactos e os dados da recolha. Se resultar de reporte, ambos referem a mesma bicicleta.
- Na abertura, o ticket guarda `quilometrosAbertura` com os quilómetros conhecidos da bicicleta; fica vazio se não forem fiáveis. A conclusão de uma revisão preventiva atualiza a referência de revisão da bicicleta conforme a secção Bicicleta.
- O prazo é **24 horas corridas desde a criação**, incluindo tickets preventivos. Exemplo: criado segunda às 10:00, vence terça às 10:00. Um ticket ainda aberto ou em curso após o prazo é apresentado como atrasado; não é automaticamente concluído.
- A descrição pode reunir diagnóstico, intervenção, peças e resultado. Ao concluir, o operador verifica segurança e demais impedimentos antes de voltar a disponibilizar a bicicleta; bateria insuficiente continua a impedir a sua atribuição.

## 10. Pagamento

Operação financeira **simulada**, com tipo, valor e estado, associada ao utilizador e à reserva e/ou utilização que lhe dá contexto. A taxa de reserva pode existir mesmo que não haja utilização. Os montantes abaixo são valores iniciais configuráveis e sujeitos a validação comercial.

### Configuração inicial

| Regra | Valor inicial |
| --- | --- |
| Taxa de reserva inicial | 5 € |
| Caução por utilização | 10 € autorizados |
| Preço por distância | 0,07 € por km |
| Duração máxima sem sobretaxa | 10 horas |
| Sobretaxa de atraso | 2 € por cada hora de atraso iniciada |

A caução e o preço por quilómetro da tabela valem até o administrador os alterar (US-ADM-04, ver [SCRUM-121](../../scrum-121.md)). A alteração aplica-se às reservas e aos levantamentos seguintes, não aos já aceites.

### Reserva e caução

- A reserva inicial cobra 5 € no momento da confirmação. Se a cobrança falhar, a reserva não fica ativa e a bicicleta não fica retida. No levantamento, os 5 € são abatidos ao custo da utilização; se o custo for inferior, a diferença é reembolsada. Ao cancelar ou expirar sem levantamento, a taxa paga não é devolvida. Não há escalões de cancelamento.
- O levantamento direto não tem taxa de reserva. Uma reserva de troca também não tem taxa nem penalização por expiração ou cancelamento.
- A caução é autorizada ao reservar ou, sem reserva, no levantamento, com o valor aceite pelo estafeta. No levantamento de uma reserva usa-se a autorização já feita. Uma falha da autorização impede a reserva ou o início, e a bicicleta não fica em uso. Se a reserva expirar sem levantamento, a caução é libertada. Uma troca mantém a mesma caução e utilização, sem nova autorização.
- A caução é garantia: não é automaticamente custo da viagem. No fecho normal, é libertada após o pagamento final bem-sucedido. Na recolha por não devolução ou abandono, ou em caso de perda confirmada manualmente, é capturada conforme o fluxo de atraso. A recolha por avaria ou acidente reportado não implica por si só retenção. Danos e falhas de pagamento são analisados pelo operador; nenhuma retenção adicional é automática. As operações são simuladas.

### Custo final e atraso

`custo = soma das distâncias dos períodos × preço/km + sobretaxa de atraso`.

A sobretaxa é zero até ao prazo efetivo inclusive; depois aplica-se a tarifa guardada por cada hora de atraso iniciada, inicialmente 2 €. Exemplos: às 10h00, 0 €; às 10h00m01s, 2 €; às 11h00, 2 €; às 11h00m01s, 4 €. O prazo continua a contar durante pausas, trocas e esperas por recolha ou substituição.

O valor da reserva inicial já pago é abatido ao custo. Se o custo ultrapassar os 5 €, cobra-se a diferença; se for inferior, reembolsa-se a diferença. Exemplo: com um custo final de 7 €, faltam pagar 2 €; com um custo de 3 €, devolvem-se 2 €. O reembolso é registado como operação financeira simulada associada ao pagamento da reserva e à utilização; se falhar, fica pendente de resolução e pode ser repetido sem duplicação.

O operador pode registar manualmente a isenção da sobretaxa quando um incidente do serviço, como avaria ou falta de vaga, for confirmado; deve indicar o motivo no registo do encerramento. A sobretaxa efetiva integra o pagamento final; `sobretaxa_calculada` conserva o valor antes de eventual isenção, pelo que não se cria uma cobrança adicional só para a sobretaxa. Uma falha no pagamento final fica registada como falha e não implica libertação automática da caução. O utilizador pode repetir o pagamento simulado e o operador acompanha o caso.

## 11. Relação com os restantes modelos

- O [modelo relacional](../erd/erd.md) detalha tabelas, chaves, relações e restrições de persistência.
- O [ciclo de vida da bicicleta](../bike-states/bike-states.md) descreve as transições de estado e as respetivas condições.
- As regras deste documento devem ser garantidas pela lógica de negócio, pela base de dados ou por ambas, conforme a responsabilidade de cada componente.
