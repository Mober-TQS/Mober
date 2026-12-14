# Como usar o Xray

---

### Quando criares cenários `.feature` novos (ex.: nova User Story)
Só precisas de registar os cenários novos **1 única vez** no Xray para o Jira lhes atribuir uma chave `SCRUM-XX`:

1. **Escreve os cenários no `.feature`** em `backend/src/test/resources/features/` com a tag da User Story no topo:
   ```gherkin
   # language: pt
   @REQ_SCRUM-42
   Funcionalidade: ...
   ```
   Confirma localmente que os testes passam (`cd backend && ./mvnw clean verify`).

2. **Corre o script de importação** a partir da raiz do repositório (ou dentro de `backend/`):
   ```bash
   ./backend/xray-import.sh
   ```
   O script pede-te o `Xray Client ID` e o `Xray Client Secret` (ou lê das variáveis de ambiente `XRAY_CLIENT_ID` e `XRAY_CLIENT_SECRET`), envia as `.feature` para o Xray e imprime uma lista com a tag de cada cenário:
   ```text
   Tags @TEST_... atribuídas pelo Xray:

     @TEST_SCRUM-101    -> Nome do novo cenário
   ```
   *(Se o projeto no Jira tiver outra chave que não `SCRUM`, passa-a como argumento: `./backend/xray-import.sh CHAVE`.)*

3. **Cola a tag `@TEST_SCRUM-...` por cima de cada cenário novo** (mantendo as tags dos cenários antigos como estavam) e faz commit:
   ```gherkin
   @TEST_SCRUM-101
   Cenário: Nome do novo cenário
   ```

A partir daí, todas as execuções futuras desse cenário passam a ser enviadas automaticamente pelo CI.

### Importação de uma única funcionalidade

Para limitar a importação a um ficheiro, passa a chave do projeto e o nome do ficheiro diretamente presente em `backend/src/test/resources/features/`. Por exemplo, para a SCRUM-114, executa a partir da raiz do repositório:

```bash
./backend/xray-import.sh SCRUM bateria_em_viagem.feature
```

Sem o segundo argumento, o script inclui todas as funcionalidades. Confirma no Jira se os testes já existem antes de repetir uma importação. Se a exportação falhar após a criação dos testes, guarda as chaves apresentadas e consulta o painel da história antes de tentar novamente.

### Testes E2E Playwright (T4 e PM5)

O workflow **E2E Playwright** consolida os XML do Failsafe numa única Test Execution. Nas branches de trabalho, consulta `xray-e2e.xml` no artefacto `e2e-playwright`. Quando é executado manualmente em `dev` ou `main`, o workflow usa os secrets `XRAY_CLIENT_ID` e `XRAY_CLIENT_SECRET` para importar também os resultados de testes falhados. O resumo da execução apresenta a ligação ao Jira. Repetir a importação cria outra execução.

Para gerar o XML localmente sem contactar o Xray, executa `python3 ../scripts/xray-e2e.py` em `backend/` após uma execução completa do perfil E2E. O ficheiro fica em `target/xray-e2e.xml`. O script rejeita resultados duplicados, contagens diferentes do resumo ou testes sem mapeamento. O Backend CI deteta os testes sem mapeamento antes do merge com `python3 scripts/xray-e2e.py --check`, que também podes executar na raiz do repositório.

O [formato JUnit do Xray](https://getxraydocs.atlassian.net/wiki/spaces/XRAYCLOUD/pages/44564745) associa histórias pela propriedade `requirements`. Mantém o mapeamento em `scripts/xray-e2e.py` por classe ou, quando uma classe abrange histórias distintas, por método. A identidade do teste genérico depende do nome da classe e do caso de teste. Confirma o impacto no Xray antes de os renomear. Não reutilizes as chaves dos testes Cucumber.

Na primeira importação confirma as ligações no painel de cobertura do Jira, em particular o levantamento associado a SCRUM-117 segundo `levantamento_de_bicicleta.feature`, pois a mesma chave aparece em `reporte_de_avaria.feature`.
