## SCRUM-XX: título curto

<!-- O título do PR começa pela chave Jira (SCRUM-XX) e a branch segue o formato SCRUM-XX-descricao-curta, criada a partir da dev. -->

### O que muda

-

### Como testar

-

### Definition of Done

- [ ] Funcionalidade acompanhada de testes (unitários e integração/BDD quando aplicável)
- [ ] `./mvnw clean verify` em `backend/` passa localmente (e `npm test` em `frontend/` / `./mvnw test` em `simulator/`, se tocados)
- [ ] Cenários Gherkin novos importados no Xray e com as tags `@TEST_SCRUM-XX`
- [ ] `Backend CI`, `Frontend CI` e SonarCloud Quality Gate a verde
- [ ] Nenhum teste apagado, ignorado ou enfraquecido e nenhuma regra do Quality Gate alterada
- [ ] Sem segredos nem dados pessoais no código ou nos commits
- [ ] Revisto e aprovado por pelo menos um colega

### Uso de IA (AI3 / AI4)

<!-- Indica se houve apoio de IA na implementação ou revisão e regista as sugestões da revisão automática aceites e rejeitadas, com uma justificação curta. -->

| Sugestão da IA | Decisão | Justificação |
| --- | --- | --- |
| | Aceite / Rejeitada | |
