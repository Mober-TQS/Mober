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
