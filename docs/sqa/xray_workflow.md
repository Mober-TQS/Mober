# Como usar o Xray a partir de agora

Este documento resume o fluxo do dia-a-dia para manter os testes do repositório ligados às User Stories no Jira através do Xray.

## 1. Como funciona

* **O Git é a fonte de verdade:** todos os cenários Cucumber (`.feature`) são escritos e editados no repositório, nunca diretamente no Jira.
* **O CI envia os resultados sozinho:** sempre que entra código em `dev` ou `main`, o workflow [`.github/workflows/backend-ci.yml`](../../.github/workflows/backend-ci.yml) executa `./mvnw clean verify` e envia automaticamente os resultados para o Xray, criando uma **Test Execution** no Jira e atualizando a cobertura das User Stories para `OK` ou `NOK`.

---

## 2. O que tens de fazer em cada situação

### Dia-a-dia (código Java, bugfixes, PRs, merges)
**Não fazes nada no Xray.**
* Mesmo que alteres passos em Java (`*Steps.java`) ou o texto de cenários `.feature` que já tenham a tag `@TEST_SCRUM-...`, o CI trata de enviar os resultados quando o código chegar a `dev` ou `main`.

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

---

### Quando criares novas classes de testes JUnit (`*IT.java`)
Os testes JUnit não usam tags `@TEST_...`:
1. Se quiseres que uma nova classe de integração conte para a cobertura no Xray, adiciona o envio do respetivo relatório `target/failsafe-reports/TEST-<pacote>.<Classe>.xml` no passo `Import test results into Xray` de [`.github/workflows/backend-ci.yml`](../../.github/workflows/backend-ci.yml) (**nunca** envies o `TEST-...RunCucumberIT.xml`, para não duplicar os cenários Cucumber).
2. Depois da primeira execução no CI, abre a respetiva User Story no Jira e associa os `Test` criados em **Add Tests > Existing tests** (só se faz uma vez).

---

## 3. Pré-requisitos no GitHub (configuração única)

Para o envio automático no CI funcionar em `dev` e `main`, o repositório no GitHub tem de ter definidos os seguintes **Repository secrets** (*Settings > Secrets and variables > Actions*):

* `XRAY_CLIENT_ID`
* `XRAY_CLIENT_SECRET`

> Nunca coloques estas chaves em ficheiros do repositório, issues ou mensagens públicas.
