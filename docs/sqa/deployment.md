# Deployment (CD) — Möber

Este guia explica como o Möber chega ao ambiente de deployment, o que está instalado na VM do grupo e como a usar no dia a dia.

| Ambiente | Publicado a partir de | Aplicação | Swagger UI |
| :--- | :--- | :--- | :--- |
| **Produção** | `main` | <http://deti-tqs-16.ua.pt:8080/> | <http://deti-tqs-16.ua.pt:8080/swagger-ui.html> |
| **Staging** | `dev` | <http://deti-tqs-16.ua.pt:8081/> | <http://deti-tqs-16.ua.pt:8081/swagger-ui.html> |

(só acessíveis dentro da rede da UA ou com a VPN da UA ligada)

---

## 1. Visão geral

Cada merge na `dev` é publicado em **staging** e cada merge na `main` é publicado em **produção**, sem intervenção manual. O staging é uma cópia separada da produção, na mesma VM, onde se ensaia cada versão antes de a levar para a `main` (secção 6).

```
merge na dev ou na main
  │
  ├─ job "build"   (runner do GitHub)   testes (./mvnw clean verify) + Quality Gate do SonarQube Cloud (só na main e nos PRs)
  │      │ só continua se passar
  ├─ job "image"   (runner do GitHub)   constrói as imagens do backend e do simulador e publica-as no GHCR
  │      │ só continua se passar
  └─ job "deploy-staging" (dev) ou "deploy" (main), no runner da VM
                                        pull das imagens + docker compose up + smoke tests do backend e da monitorização
```

- Se os testes ou o Quality Gate falharem, os jobs seguintes não correm.
- Os pull requests e os pushes para as restantes branches só correm o job `build`. Nunca fazem deploy nem chegam à VM.
- O workflow está em [`.github/workflows/backend-ci.yml`](../../.github/workflows/backend-ci.yml).

### Porquê um self-hosted runner

A VM está na rede interna da UA, onde o GitHub não consegue entrar (não há SSH a partir de fora). Por isso instalámos na VM um **GitHub Actions self-hosted runner**: um serviço que se liga ao GitHub (de dentro para fora), fica à espera de jobs e corre-os localmente. Só os jobs `deploy` e `deploy-staging` usam este runner; tudo o que é pesado (compilar, testar, construir a imagem) corre nos runners do GitHub, porque a VM tem poucos recursos.

---

## 2. A VM

| | |
| :--- | :--- |
| Host | `deti-tqs-16.ua.pt` (192.168.160.40) |
| Sistema | Ubuntu Server 24.04 LTS |
| Recursos | ~3.7 GB RAM, ~1 GB swap, 63 GB disco |
| Acesso | SSH, só a partir da rede da UA ou com VPN |
| Autenticação | Credenciais da conta universal da UA |

### Entrar na VM

Cada membro do grupo tem conta na VM com o seu utilizador da UA (a parte antes de `@ua.pt`):

```bash
ssh <utilizador-ua>@deti-tqs-16.ua.pt
```

Na primeira ligação o SSH pede para confirmar a impressão digital do servidor (responde `yes`) e é criada a tua pasta pessoal.

### Regras de utilização

- **Recursos limitados.** Não instales serviços nem imagens Docker que o projeto não use. O disco e a RAM são partilhados por tudo o que corre na VM.
- **Não alteres a gama de redes do Docker.** As redes Docker têm de ficar em `10.139.x.x`. A gama `172.18.x.x` entra em conflito com a VPN da UA e deixa a VM inacessível (ver secção 3).
- **Não corras `./run.sh` do runner à mão** nem o reconfigures: ele já corre como serviço.
- **Nunca uses `docker system prune --volumes` nem `docker volume rm`.** Apagam a base de dados de produção.
- **Deploys fazem-se pelo pipeline, não à mão.** Se precisares de voltar a publicar, volta a correr o workflow no GitHub (secção 7).

---

## 3. O que está instalado na VM

### Docker

- Instalado pelos pacotes do Ubuntu (`docker.io` e `docker-compose-v2`), **não pelo snap**: a versão snap ignora o ficheiro de configuração abaixo.
- `/etc/docker/daemon.json` define de onde o Docker tira as sub-redes das suas redes:

  ```json
  {
    "default-address-pools": [
      { "base": "10.139.0.0/16", "size": 24 }
    ]
  }
  ```

  Por omissão, o Docker usaria `172.17.0.0`–`172.31.0.0`, e o `docker compose` podia criar uma rede em `172.18.x.x`, a gama que entra em conflito com a VPN. Com esta configuração, cada rede nova recebe um bloco `10.139.N.0/24`.

- Os teus comandos `docker` precisam de `sudo`, a não ser que o teu utilizador esteja no grupo `docker` (o que dá acesso equivalente a root na VM).

### Utilizador `gha` e GitHub Actions runner

| | |
| :--- | :--- |
| Utilizador | `gha` (sem password, só para o runner; pertence ao grupo `docker`) |
| Pasta do runner | `/home/gha/actions-runner` (versão 2.338.2) |
| Pasta de trabalho dos jobs | `/home/gha/actions-runner/_work/Mober/Mober` |
| Serviço systemd | `actions.runner.Mober-TQS-Mober.deti-tqs-16.service` (arranca sozinho com a VM) |
| Nome no GitHub | `deti-tqs-16` |
| Labels | `self-hosted`, `Linux`, `X64`, `mober-vm` |

Os jobs `deploy` e `deploy-staging` escolhem este runner com `runs-on: [self-hosted, mober-vm]`.

A pasta `/home/gha` só pode ser aberta pelo `gha`. Para correr algo lá dentro, usa por exemplo `sudo -iu gha` ou `sudo bash -c 'cd /home/gha/actions-runner && ...'`.

---

## 4. Configuração no GitHub

| Onde | O quê |
| :--- | :--- |
| Settings → Actions → Runners | Runner `deti-tqs-16`, deve aparecer **Idle** (livre) ou **Active** (a correr um job). |
| Settings → Actions → General → Fork pull request workflows | **Require approval for all external contributors**: quem não é da organização Mober-TQS precisa de aprovação para correr workflows. Protege a VM de código vindo de forks. |
| Settings → Secrets and variables → Actions | `DB_PASSWORD` (password do Postgres de produção) e `MOBER_JWT_SECRET` (chave que assina os JWT; mínimo 32 bytes). `MOBER_ADMIN_EMAIL` e `MOBER_ADMIN_PASSWORD` (8 a 72 caracteres) criam o primeiro administrador no arranque, se o email ainda não existir; mudar a password depois não altera a conta. Nunca os coloques no código nem em mensagens. |
| Settings → Environments → Environment secrets | Em `staging` e `production`, definir `GRAFANA_USER` e `GRAFANA_PASSWORD` antes do primeiro deploy. Usar passwords únicas por ambiente. O script interrompe o deploy se faltar algum destes valores ou se a password for `admin`. |
| Packages (organização) | Imagens `ghcr.io/mober-tqs/mober-backend`, e `ghcr.io/mober-tqs/mober-simulator`, com uma tag por commit (SHA). A `latest` é sempre da `main`. Em cada pacote, *Package settings → Manage Actions access* tem de dar **Write** ao repositório `Mober`. |
| Environments | `production` e `staging`: o GitHub mostra aqui o histórico de deploys e o URL de cada ambiente. O `staging` tem os seus próprios `DB_PASSWORD`, `MOBER_JWT_SECRET`, `MOBER_ADMIN_EMAIL` e `MOBER_ADMIN_PASSWORD`. **Não apagues nenhum:** o GitHub usaria, sem avisar, o da produção com o mesmo nome. |

---

## 5. O que corre na VM (produção)

O deploy usa o [`docker-compose.yml`](../../docker-compose.yml) da raiz com o nome de projeto fixo `mober` e levanta seis serviços:

| Container | Imagem | Porta | Notas |
| :--- | :--- | :--- | :--- |
| `mober-backend` | `ghcr.io/mober-tqs/mober-backend:<sha do commit>` | `8080` (pública na rede da UA) | Limite de 768 MB de RAM; reinicia sozinho. |
| `mober-database` | `postgres:17-alpine` | `5432` só em `127.0.0.1` | Dados no volume `mober_database-data`, que sobrevive aos deploys. |
| `mober-mqtt-broker` | `eclipse-mosquitto:2.0.22` | `1883` só em `127.0.0.1` | Sem autenticação, por isso não é exposto à rede. Limite de 64 MB. |
| `mober-telemetry-simulator` | `ghcr.io/mober-tqs/mober-simulator:<sha do commit>` | — | Faz de frota (não há bicicletas reais): publica a telemetria que o backend consome. Limite de 256 MB. |
| `mober-prometheus` | `prom/prometheus:v3.1.0` | `9090` só em localhost | Recolhe métricas do backend a cada 5 segundos. |
| `mober-grafana` | `grafana/grafana:11.4.0` | `3000` só em localhost | Carrega automaticamente a datasource e o dashboard. |

### O que o job `deploy` faz, passo a passo

1. Faz checkout do commit (para ter o `docker-compose.yml`).
2. Faz login no GHCR com o token do próprio workflow.
3. Executa [deploy-stack.sh](../../scripts/deploy-stack.sh) com o projeto `mober`. Valida a configuração, obtém as imagens e arranca os quatro serviços da aplicação. O Compose mantém os containers de monitorização quando a imagem e a configuração se mantêm. Cada serviço tem uma label com o hash dos ficheiros e a identidade das pastas montadas. Alterar uma regra do Prometheus ou substituir a pasta que a contém faz o Compose recriar esse serviço, preservando o volume de métricas.
4. Testa `/api/status` até 30 vezes, com intervalos de 5 segundos. Depois executa [smoke-monitoring.py](../../scripts/smoke-monitoring.py) com Python 3 no runner. O teste verifica as métricas JVM, o estado do scrape, a base de dados do Grafana, os quatro painéis e a consulta `up{job="mober-backend"}` através da datasource. Repete as verificações a cada 5 segundos durante cerca de 150 segundos. Se falhar, o job falha sem rollback automático.
5. Apaga as imagens que já não estão em uso, para não encher o disco.

---

## 6. Staging

Uma segunda stack na mesma VM, criada com o mesmo `docker-compose.yml`. Só mudam o projeto e estas variáveis, definidas no job `deploy-staging`:

| | Produção | Staging | Variável |
| :--- | :--- | :--- | :--- |
| Projeto Docker | `mober` | `mober-staging` | opção `-p` |
| Containers | `mober-…` | `mober-staging-…` | `MOBER_CONTAINER_PREFIX` |
| Prometheus (localhost) | `9090` | `9091` | `MOBER_PROMETHEUS_PORT` |
| Grafana (localhost) | `3000` | `3001` | `MOBER_GRAFANA_PORT` |
| Aplicação | `8080` | `8081` | `MOBER_PORT` |
| PostgreSQL (só em `127.0.0.1`) | `5432` | `5433` | `MOBER_DB_PORT` |
| MQTT (só em `127.0.0.1`) | `1883` | `1884` | `MOBER_MQTT_PORT` |
| Base de dados | `mober_database-data` | `mober-staging_database-data` | automático, pelo projeto |

- **Dados.** Os hubs e as bicicletas do cenário são criados no primeiro arranque. A base de dados mantém-se entre deploys, para se ensaiar também a atualização do esquema. Não uses dados pessoais reais.
- **Ficheiros.** O job copia o compose, o `mober.yml` e a pasta `observability/` para `/home/gha/mober-staging` e arranca a partir daí. O runner precisa de `rsync`. A sincronização remove os ficheiros obsoletos apenas em `/home/gha/mober-staging/observability/`. Mantém as alterações a essa configuração no Git. Não pode usar a pasta de trabalho do runner: a produção lê de lá o seu `mober.yml` quando reinicia, e o checkout da produção limpa essa pasta.

### Monitorização

O Grafana e o Prometheus só publicam portas em `127.0.0.1` na VM. Os smoke tests correm na própria VM. Para aceder a partir do teu computador, liga-te à rede da UA ou à VPN e abre um túnel SSH com uma conta autorizada na VM. Substitui `utilizador-ua` pelo teu nome de utilizador.

```bash
ssh -N -o ExitOnForwardFailure=yes \
  -L 127.0.0.1:13001:127.0.0.1:3001 -L 127.0.0.1:19091:127.0.0.1:9091 \
  -L 127.0.0.1:13000:127.0.0.1:3000 -L 127.0.0.1:19090:127.0.0.1:9090 \
  utilizador-ua@deti-tqs-16.ua.pt
```

Mantém o terminal aberto e usa as credenciais do Grafana do ambiente escolhido. Para fechar o túnel, usa Ctrl+C.

| Ambiente | Grafana | Prometheus |
| --- | --- | --- |
| Staging | [Dashboard](http://127.0.0.1:13001/d/mober-golden-signals) | [Targets](http://127.0.0.1:19091/targets) · [Alertas](http://127.0.0.1:19091/alerts) |
| Produção | [Dashboard](http://127.0.0.1:13000/d/mober-golden-signals) | [Targets](http://127.0.0.1:19090/targets) · [Alertas](http://127.0.0.1:19090/alerts) |

- **Diagnóstico.** Se o dashboard estiver vazio, confirma que o target `mober-backend` está UP e que a datasource aponta para `http://prometheus:9090`. As portas internas são iguais nos dois ambientes. As [regras](../../observability/prometheus/alerts.yml) avaliam indisponibilidade, erros 5xx e latência p95.
- **Credenciais.** O Grafana cria o administrador no primeiro arranque. Alterar apenas os secrets não atualiza a conta guardada em `grafana-data`. Se o smoke test devolver 401, verifica a correspondência entre a conta e os secrets do ambiente.
- **Retenção.** Cada projeto tem o seu volume `prometheus-data`. O primeiro limite atingido determina a retenção, por omissão 7 dias (`MOBER_PROMETHEUS_RETENTION`) ou 1 GiB (`MOBER_PROMETHEUS_RETENTION_SIZE`). Reserva espaço adicional para os dados em escrita.

### Comandos do staging

> **Escreve sempre `-p mober-staging`.** Sem essa opção, o projeto pode ser o `mober`, que é a produção, e um `down -v` apagaria a base de dados real.

**Ver os logs**

```bash
sudo docker logs -f --tail 200 mober-staging-backend
```

**Parar**, por exemplo para libertar memória ou CPU (os dados mantêm-se). Usa `stop` e não `down`: cada deploy apaga as imagens sem containers, e depois não conseguirias arrancar à mão.

```bash
sudo docker compose -p mober-staging stop
```

**Voltar a arrancar**

```bash
sudo docker compose -p mober-staging start
```

**Recomeçar com a base de dados vazia.** O comando abaixo apaga também as métricas e as contas do Grafana de staging. Também é preciso fazê-lo se mudares o `DB_PASSWORD` do staging, porque o Postgres só o lê quando cria a base de dados. Depois, volta a correr o job `deploy-staging` mais recente no GitHub.

```bash
sudo docker compose -p mober-staging down -v
```

### Testes de carga

Os testes k6 correm contra o staging, **nunca contra a produção**: criam contas e alteram dados. Ver [`performance/k6/README.md`](../../performance/k6/README.md). O CPU da VM é partilhado, por isso um teste de carga em staging também abranda a produção: não os corras durante demonstrações.

---

## 7. Tarefas comuns

Todos estes comandos correm na VM, depois de entrares por SSH, e referem-se à produção. Os do staging estão na secção 6.

**Ver o que está a correr**

```bash
sudo docker ps
```

**Ver os logs do backend** (`Ctrl+C` para sair)

```bash
sudo docker logs -f --tail 200 mober-backend
```

**Confirmar que a aplicação responde**

```bash
curl -i http://localhost:8080/api/status
```

**Reiniciar o backend** (sem novo deploy)

```bash
sudo docker restart mober-backend
```

**Abrir a consola do Postgres de produção**

```bash
sudo docker exec -it mober-database psql -U mober -d mober
```

**Ver o estado do runner**

```bash
sudo systemctl status actions.runner.Mober-TQS-Mober.deti-tqs-16.service
```

**Ver os logs do runner**

```bash
sudo journalctl -u actions.runner.Mober-TQS-Mober.deti-tqs-16.service -n 100
```

**Ver o espaço em disco e o que o Docker ocupa**

```bash
df -h / && sudo docker system df
```

**Verificar recursos antes da promoção para produção**

Na VM, recolhe uma referência antes do deploy de staging e repete os comandos após os smoke tests e durante tráfego representativo em staging. Regista a hora, o commit e os ambientes ativos para comparar as amostras.

```bash
free -h
df -h /
nproc
vmstat 2 5
sudo docker stats --no-stream --format 'table {{.Name}}	{{.MemUsage}}	{{.CPUPerc}}' | grep '^mober-'
sudo docker ps -aq --filter name=^/mober- | xargs -r sudo docker inspect \
  --format '{{.Name}} estado={{.State.Status}} reinícios={{.RestartCount}} OOM={{.State.OOMKilled}}'
```

Compara a memória disponível (`available`), a atividade de swap (`si` e `so` após a primeira linha do `vmstat`) e os reinícios. Investiga falhas por falta de memória (`OOM=true`), reinícios inesperados ou swap persistente antes de promover. Se apenas staging já tiver monitorização, reserva margem para uma segunda instância de cada serviço e para o PostgreSQL, o runner e o sistema operativo. A retenção do Prometheus não limita todo o espaço usado pelo Docker.

**Voltar a publicar ou fazer rollback.** No GitHub, vai a Actions → Backend CI, abre a execução do commit que queres em produção e volta a correr só o job `deploy` (ícone de re-run ao lado do job). O job `deploy` usa sempre a imagem do commit dessa execução, por isso voltar a correr uma execução antiga repõe essa versão, sem recompilar nem voltar a testar.

---

## 8. Resolução de problemas

| Sintoma | O que verificar |
| :--- | :--- |
| O job `deploy` fica em *Waiting for a runner* | O runner está offline. Na VM, `sudo systemctl status actions.runner.Mober-TQS-Mober.deti-tqs-16.service`; se estiver parado, `sudo systemctl start ...` com o mesmo nome. |
| `denied` ao publicar ou ao fazer pull de uma imagem | No GitHub, abre o pacote indicado no erro (`mober-backend` ou `mober-simulator`) → Package settings → Manage Actions access e dá acesso **Write** ao repositório `Mober`. |
| O Quality Gate falha com uma cobertura muito baixa ou bugs inesperados | Procura `HTTP Status: 429` no log do passo do Sonar. É o Maven Central a recusar pedidos e a análise fica incompleta: volta a correr o job. |
| O smoke test falha | Lê os logs no próprio job ou com `sudo docker logs mober-backend`. Causas comuns: secret em falta ou `MOBER_JWT_SECRET` com menos de 32 bytes. |
| A VM deixa de responder pela VPN depois de um deploy | Uma rede Docker ficou em `172.18.x.x`. Confirma `/etc/docker/daemon.json` e vê as redes com `sudo docker network inspect $(sudo docker network ls -q) \| grep Subnet`. |
| Disco cheio | `sudo docker system df`; apaga imagens sem uso com `sudo docker image prune -af` (nunca com `--volumes`). |

### Levantamentos que exigem revisão manual

A recuperação usa até três comandos de desbloqueio por tentativa, incluindo o inicial. O limite é configurável em `mober.pickup.max-unlock-attempts`. Se o resultado continuar incerto, o mapa mostra a referência da tentativa. Um operador ou administrador deve verificar que a bicicleta está no posto de levantamento e fisicamente bloqueada antes de confirmar a resolução no Swagger com `POST /api/pickup-reviews/{requestId}/confirm-secured`. A confirmação liberta a bicicleta e a caução.

No arranque, o backend migra chaves estrangeiras antigas de `usage_period.usage_id` que apontavam para `fleet_usage`. A migração conserva os IDs e os dados históricos. Se as duas tabelas contiverem IDs sobrepostos ou dados incompatíveis, o arranque falha para que a equipa possa reconciliar os registos sem perder o histórico.

### Reinstalar o runner

Se for preciso registar o runner de novo (por exemplo, se for removido no GitHub):

1. No GitHub: Settings → Actions → Runners → New self-hosted runner → Linux x64, e copia o token.
2. Na VM, remove o serviço e a configuração antiga:

   ```bash
   sudo bash -c 'cd /home/gha/actions-runner && ./svc.sh stop && ./svc.sh uninstall'
   ```

   ```bash
   sudo -iu gha bash -c 'cd ~/actions-runner && ./config.sh remove --token <TOKEN>'
   ```

3. Regista-o outra vez e instala o serviço:

   ```bash
   sudo -iu gha bash -c 'cd ~/actions-runner && ./config.sh --url https://github.com/Mober-TQS/Mober --token <TOKEN> --labels mober-vm --unattended'
   ```

   ```bash
   sudo bash -c 'cd /home/gha/actions-runner && ./svc.sh install gha && ./svc.sh start'
   ```

---

## 9. Correr a mesma stack localmente

O `docker-compose.yml` também funciona na tua máquina. Sem `IMAGE_TAG` definido, o backend é construído a partir de `./backend`:

```bash
docker compose up -d --build database broker backend simulator
```

```bash
curl -i http://localhost:8080/api/status
```

Para incluir a monitorização, define `GRAFANA_USER` e uma `GRAFANA_PASSWORD` própria para desenvolvimento no ficheiro local `.env` (ver [.env.example](../../.env.example)). Com o backend em execução, corre o comando seguinte.

```bash
docker compose up -d prometheus grafana
```

Abre o [Grafana local](http://localhost:3000/d/mober-golden-signals) e o [Prometheus local](http://localhost:9090/targets). Se as portas estiverem ocupadas, altera `MOBER_GRAFANA_PORT` e `MOBER_PROMETHEUS_PORT` no `.env`.

### Testes de regressão da monitorização

O job `build` do Backend CI executa estes testes em cada push e pull request. Para os repetir na raiz do repositório, usa Python 3, Bash, rsync e Docker com Compose.

```bash
python3 -B -m unittest discover -s scripts -p 'test_*.py' -v
```

Os testes simulam falhas dos serviços, verificam as portas e preparam o staging numa pasta temporária. O `promtool` da imagem definida no Compose valida as regras de alerta e avalia a query do painel 5xx com séries sintéticas. O primeiro arranque pode precisar de descarregar a imagem. A suite não usa os secrets dos ambientes nem contacta a VM.
