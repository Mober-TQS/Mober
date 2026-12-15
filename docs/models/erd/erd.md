# Modelo relacional do Möber

O [diagrama relacional](erd.mmd) descreve as tabelas e relações do serviço. Este documento complementa o [modelo de domínio](../domain/domain-model.md) e especifica as principais restrições de persistência.

O esquema é uma proposta lógica e não uma migração executável. Os instantes devem preservar o fuso horário; por exemplo, com `timestamptz` em PostgreSQL e tratamento em UTC.

## Tabelas

| Tabela | Para que serve |
| --- | --- |
| `UTILIZADOR` | Conta, password em hash, um papel e estado da conta. |
| `HUB` | Posto, coordenadas, capacidade e indicação de que está ativo. |
| `BICICLETA` | Inventário, hub atual, estado, bateria, quilómetros e bloqueio conhecidos. |
| `RESERVA` | Histórico de reservas iniciais e de troca, incluindo as expiradas. |
| `UTILIZACAO` | Serviço contínuo de um estafeta, agregando as trocas e os valores tarifários aplicados. |
| `PERIODO_USO` | Intervalo de uso de uma bicicleta específica, incluindo hubs de início e fim e distância. |
| `LEITURA_TELEMETRIA` | Leituras da bicicleta para histórico e cálculo de distância. |
| `REPORTE_AVARIA` | Problema comunicado pelo estafeta, classificado como avaria ou acidente. |
| `TICKET_MANUTENCAO` | Ticket de avaria, acidente, revisão preventiva ou recolha por não devolução; inclui quilómetros na abertura e dados de eventual recolha. |
| `PAGAMENTO` | Operações financeiras simuladas ligadas à reserva e/ou utilização. |
| `ALTERACAO_TARIFAS` | Histórico das alterações da caução e do preço por quilómetro, com quem as fez e quando. |

Cada utilizador tem um único papel. O papel é representado por uma coluna de `UTILIZADOR`, sem tabela própria.

## Atraso e histórico financeiro

- `UTILIZACAO.prazo_devolucao_em` guarda o prazo fixado no início: inicialmente, `inicio_em` mais 10 horas. A tarifa horária aplicada também é guardada no início, para preservar as regras daquela utilização.
- O atraso compara o instante atual ou `fim_em` com `prazo_devolucao_em`, sem estado adicional. O prazo não é suspenso durante a espera por recolha ou substituição.
- `sobretaxa_calculada` é o valor calculado antes da isenção, nulo até ao apuramento; uma isenção autorizada é registada em `isencao_sobretaxa` e `motivo_isencao`. A sobretaxa efetiva integra o pagamento final, evitando uma cobrança adicional duplicada.
- Na devolução normal, o hub e o fim do período, o fim da utilização e o estado da bicicleta devem ser consistentes numa transação. A confirmação física não é anulada por falha posterior do pagamento, que permanece registada para resolução. A chave única da operação protege contra repetição da cobrança.
- Os instantes devem satisfazer `prazo_devolucao_em > inicio_em` e, quando existir, `fim_em >= inicio_em`. A sobretaxa calculada não pode ser negativa; o motivo é obrigatório quando existe isenção.
- A perda confirmada é registada na utilização com `perda_confirmada_em`, `perda_confirmada_por_id` e `motivo_perda`, preenchidos em conjunto. A identidade deve corresponder a um operador ou administrador autorizado. Os dados e o resultado da captura da caução preservam-se no histórico; a confirmação não regista uma devolução fictícia.

## Relações e nulabilidade

- Uma bicicleta pode não ter hub atual; um hub pode ter várias bicicletas. Uma bicicleta em manutenção ou retirada não ocupa um lugar de hub. Atribuir uma bicicleta a um hub e verificar a vaga exige uma transação protegida contra concorrência.
- Uma reserva pertence a um utilizador, uma bicicleta e um hub de levantamento. Uma reserva inicial pode ainda não ter utilização; uma reserva de troca tem de referir a utilização ativa do mesmo utilizador. Cancelar ou expirar uma reserva não cria período de uso.
- Uma utilização pertence a um utilizador e tem um ou mais períodos históricos. Após recolha por avaria, pode continuar ativa sem período aberto enquanto aguarda a troca. Um período pertence a uma utilização e uma bicicleta. `reserva_id` é opcional e único: há levantamentos diretos, e uma reserva só pode originar um período.
- Os hubs de levantamento e devolução são relações históricas separadas. `hub_devolucao_id` fica vazio enquanto o período está aberto ou se o operador confirmar uma recolha excecional, registada num ticket associado ao mesmo período e bicicleta.
- Após recolha por avaria ou acidente, o prazo de decisão é calculado a partir de `TICKET_MANUTENCAO.recolhido_em` mais 30 minutos; o ticket deve referir o período da utilização. Uma reserva de troca ativa mantém o respetivo prazo próprio.
- `UTILIZACAO.utilizador_ativo_id`, `PERIODO_USO.bicicleta_ativa_id` e `PERIODO_USO.utilizacao_ativa_id` só estão preenchidos enquanto a utilização ou o período estão abertos. Por serem únicos, garantem a exclusividade da restrição 5.
- `REPORTE_AVARIA.latitude` e `longitude` guardam onde estava a bicicleta quando a avaria foi reportada. `TICKET_MANUTENCAO.origem` distingue os tickets criados à mão dos que nascem de um reporte.
- Uma leitura pertence a uma bicicleta e possui um identificador de mensagem para impedir processamento duplicado. A posição e a bateria podem estar ausentes conforme o contrato; se as coordenadas existirem, latitude e longitude devem ser preenchidas em conjunto. `hub_externo_id` guarda a referência recebida do simulador e não altera, por si só, o hub operacional.
- Cada reporte pertence a uma bicicleta e ao utilizador que o submeteu; o tipo obrigatório é `AVARIA` ou `ACIDENTE`. O ticket é inicialmente criado com o mesmo tipo; uma correção pelo operador altera o ticket e conserva o tipo inicialmente submetido no reporte. Um ticket pode ser preventivo, sem reporte; se tiver reporte, é único e tem de se referir à mesma bicicleta. O sistema cria o reporte e o respetivo ticket na mesma transação: a FK única garante no máximo um ticket por reporte, mas é a transação que garante que nenhum reporte fica sem ticket.
- Um ticket de tipo `RECOLHA_NAO_DEVOLVIDA` exige o período de uso e a mesma bicicleta. Na recolha por avaria ou por não devolução, regista o operador que confirmou a recuperação física, a data e o local. Um ticket `ABERTO` pode não ter responsável; ao assumir o ticket, o operador atribui-o a si e passa-o a `EM_CURSO`, que exige exatamente um responsável autorizado. Cada ticket tem no máximo um responsável.
- Um pagamento pertence ao utilizador e a pelo menos uma reserva ou utilização; ambas as ligações podem existir se forem coerentes com o mesmo utilizador e fluxo. Uma reserva expirada pode ter pagamento sem utilização. A referência única da operação protege tentativas repetidas; não deve conter dados do cartão. Um reembolso da reserva é uma operação simulada distinta, ligada à reserva e à utilização, com valor, estado e referência únicos; uma captura ou libertação de caução é igualmente registada como operação própria.

## Restrições e garantias

O diagrama não representa todas as regras. Na implementação, garantem-se pelo menos:

1. **Identidade:** email obrigatório, normalizado e único sem distinguir maiúsculas; hash da password obrigatório; papel e estado restritos aos valores acordados. Em cada pedido, verificar o estado atual da conta e autorizar às contas suspensas apenas autenticação, consulta da situação e histórico próprios e pagamento de valores pendentes.
2. **Validação:** capacidade positiva; latitude entre -90 e 90; longitude entre -180 e 180; bateria entre 0 e 100; distância, quilómetros e montantes não negativos. Dados opcionais continuam sujeitos a validação quando presentes.
3. **Disponibilidade:** estado `DISPONIVEL`, associação a um hub ativo, bateria conhecida e no mínimo configurado, e ausência de impedimento por avaria. Não existem contadores de vagas independentes nesta proposta.
4. **Capacidade:** a atribuição, devolução, transferência e redução de capacidade usam controlo transacional. Uma opção é bloquear o hub, contar a ocupação atual e só então aplicar a alteração. Todas as operações que mudam a ocupação têm de seguir a mesma regra.
5. **Exclusividade:** no máximo uma utilização ativa e uma reserva ativa por estafeta; no máximo uma reserva ativa e um período de uso aberto por bicicleta; no máximo um período aberto por utilização. Em PostgreSQL, índices únicos parciais são uma opção para estas regras. O prazo da reserva deve ser verificado na operação, pois um índice de estado não expira registos automaticamente.
6. **Consistência:** reserva, utilização, período e pagamento associados têm de pertencer ao mesmo utilizador e referir a bicicleta e o hub apropriados. Os estados e as transições são validados no backend. Uma reserva de troca requer uma utilização ativa.
7. **Avarias:** um estafeta só reporta a bicicleta do seu período de uso aberto. O reporte cria um ticket e muda `estado_operacional` de `EM_USO` para `SUSPEITA_AVARIA`; o período mantém-se aberto até à recolha. O estafeta para de utilizar a bicicleta e não a devolve ao hub; o operador/técnico confirma a recolha e encaminha-a para manutenção. Se `impedida_avaria` for usado como indicador rápido, a transação que abre ou resolve o ticket tem de o manter consistente; não se limpa enquanto existir impedimento por resolver. Permite-se no máximo um reporte aberto por bicicleta, identificando-o pelo estado do ticket associado e protegendo a criação concorrente. **Implementação atual (SCRUM-117):** a viagem termina logo no reporte, em vez de o período ficar aberto até à recolha.
8. **Histórico:** bicicletas retiradas, hubs, utilizadores, reservas e utilizações com referências históricas não são apagados em cascata. Uma utilização concluída conserva os preços aplicados; alterações futuras da configuração não alteram o seu histórico financeiro.
9. **Dados financeiros:** usar tipo decimal apropriado para dinheiro, não `float`; definir arredondamento e precisão nas migrações. A autorização, libertação e cobrança são operações simuladas distinguíveis pelo tipo e estado. O ciclo de estados e a reconciliação com a gateway de teste devem ser detalhados antes da implementação.
10. **Telemetria:** mensagens repetidas não contam duas vezes; uma leitura atrasada não substitui o estado atual mais recente. Fechar um período sem distância fiável requer tratamento manual, sem inventar quilómetros.
11. **Troca após recolha:** registar o instante de recolha no ticket e validar a sua ligação ao período. Processar o prazo de decisão e a expiração da reserva de forma idempotente e transacional, usando o instante efetivo do limite; uma reserva ativa mantém o seu próprio prazo.
12. **Recolha por não devolução:** ao atingir 12 horas de atraso face ao prazo efetivo, a utilização é destacada para análise, sem confirmar abandono nem executar recolha ou captura automaticamente. A abertura de um ticket não altera o estado nem fecha o período. A confirmação da recolha exige responsável autorizado, local e instante; fecha o período e a utilização sem hub de devolução e encaminha a bicicleta para `MANUTENCAO`, de forma consistente. O pagamento é separado e tentativas repetidas não duplicam o fecho ou a cobrança.
13. **Revisão preventiva:** `quilometros_abertura` guarda a leitura fiável à criação do ticket. `quilometros_ultima_revisao` regista a referência fiável à conclusão de `REVISAO_PREVENTIVA`; os outros tipos não a alteram. A referência é zero apenas quando a bicicleta é conhecida como nova sem revisão; se desconhecida, fica nula. O aviso de revisão é dado aos 1 000 km desde a referência, sem criação automática de ticket. A atualização da revisão e do ticket deve ser transacional.

O desenho preserva os valores aplicados em colunas da reserva (taxa e preço por quilómetro) e da utilização. A caução e o preço em vigor são os da última linha de `ALTERACAO_TARIFAS` (a de maior `id`) ou, sem linhas, os iniciais da configuração. A tabela só recebe inserções e não tem relações: `alterado_por_id` guarda o identificador da conta sem chave estrangeira. O prazo aplicado e as demais regras do [domain-model.md](../domain/domain-model.md) aplicam-se, mas não ficam garantidos apenas pelas cardinalidades.

## Integração e limites
- A relação entre a bicicleta e a leitura exige alinhar `identificador_frota` com `fleetId`/`vehicleId` do simulador. Antes de implementar, confirmar se um identificador é único globalmente ou se é necessária a combinação dos dois.
- Recolhas excecionais e resolução de pagamentos falhados precisam de ser refletidas na API, no fluxo operacional e nos testes. O diagrama não substitui as migrações nem as validações de negócio.
- A retenção de telemetria, os índices concretos, as precisões decimais e a estratégia de migração devem ser decididos quando se escolher a base de dados. A proposta atual inclui dados suficientes para suportar o fluxo e não obriga a criar todos os componentes num único incremento.
