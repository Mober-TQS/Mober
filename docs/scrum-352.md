# SCRUM-352: Interface de gestão de frota

> **Issue:** registar hubs e bicicletas, ativar, desativar e retirar bicicletas, movê-las entre hubs e registar a bateria.

Estas operações já existiam na API ([SCRUM-52](scrum-52.md) e [SCRUM-53](scrum-53.md)), mas só se usavam por pedidos HTTP. Esta issue acrescenta a página **Frota** (`fleet.html` e `js/fleet.js`). As regras, as permissões e a API não mudaram.

## Quem pode o quê

A página é a mesma para os dois perfis e mostra a cada um só o que a API lhe permite (BR-INV-09 e BR-INV-13). O estafeta é redirecionado para o perfil.

| Operação | ADMIN | OPERATOR | Estado da bicicleta |
| :--- | :---: | :---: | :--- |
| Consultar, pesquisar e filtrar | Sim | Sim | Todos |
| Registar hubs e bicicletas | Sim | Não | — |
| Mover para outro hub e registar a bateria | Sim | Sim | `DISPONIVEL` |
| Desativar | Sim | Não | `DISPONIVEL` |
| Ativar, escolhendo o hub | Sim | Não | `MANUTENCAO` |
| Retirar, com confirmação | Sim | Não | `DISPONIVEL` ou `MANUTENCAO` |

O enunciado atribui o registo e o ciclo de vida ao «service operator». Na Möber, esse papel está dividido entre `ADMIN` e `OPERATOR`, e mantiveram-se as permissões já definidas.

## Comportamento

- **Quem decide é o servidor.** Numa recusa, a página mostra o motivo que ele dá e mantém o painel aberto.
- **Dados desatualizados (409):** as listas são recarregadas e o painel passa a mostrar o estado real da bicicleta.
- **Mover** envia como origem o hub que a página mostrava, para o servidor recusar se a bicicleta já não estiver lá (BR-INV-11).
- **Escolha de hub:** só aparecem hubs ativos com vagas e, ao mover, sem o hub atual.
- **Limites dos campos:** são os mesmos do servidor, porque o 400 de validação não diz qual o campo errado. No `pattern`, o hífen tem de estar escapado (`[A-Za-z0-9_\-]`); sem isso, o browser ignora a regra sem avisar.
- **Um pedido de cada vez:** os botões ficam desativados até chegar a resposta.

## Testes

| Tipo | Ficheiro | O que verifica |
| :--- | :--- | :--- |
| Frontend (jsdom) | `fleet.test.js` | Listas e filtros, ações por perfil e estado, pedidos enviados, limites dos campos, recusas e falhas |
| Browser (Playwright) | `FleetWebIT` | Registo, ciclo de vida, movimento e bateria, confirmados no ecrã e na base de dados; hub que enche entretanto; acesso do estafeta; acessibilidade |

As regras e os limites do servidor continuam cobertos por `FleetServiceTest`, `FleetControllersTest`, `gestao_de_frota.feature` e `rebalanceamento.feature`, por isso não há cenários Gherkin novos. O `FleetWebIT` corre com `./mvnw clean verify -Pe2e` e está associado a esta issue em `scripts/xray-e2e.py`.

## Limites conhecidos

- Não é possível editar nem desativar hubs: a API não o permite.
- Uma bicicleta registada na página não existe no simulador. Pode ser gerida e ter a bateria registada, mas não envia telemetria e o simulador recusa desbloqueá-la. Para demonstrar um levantamento, usar uma bicicleta do cenário.
- As listas não se atualizam sozinhas: mudam depois de cada operação ou com o botão **Atualizar**.
