# Deployment (CD) — Möber

Este guia explica como o Möber chega ao ambiente de deployment, o que está instalado na VM do grupo e como a usar no dia a dia.

**URL da aplicação:** <http://deti-tqs-16.ua.pt:8080/api/status> · Swagger UI: <http://deti-tqs-16.ua.pt:8080/swagger-ui.html>
(só acessível dentro da rede da UA ou com a VPN da UA ligada)

---

## 1. Visão geral

Cada merge na `main` é publicado automaticamente na VM, sem intervenção manual:

```
merge na main
  │
  ├─ job "build"   (runner do GitHub)   testes (./mvnw clean verify) + Quality Gate do SonarQube Cloud
  │      │ só continua se passar
  ├─ job "image"   (runner do GitHub)   constrói as imagens do backend e do simulador e publica-as no GHCR
  │      │ só continua se passar
  └─ job "deploy"  (runner na VM)       pull das imagens + docker compose up + smoke test a /api/status
```

- Se os testes ou o Quality Gate falharem, os jobs `image` e `deploy` não correm.
- Os pull requests e os pushes para outras branches só correm o job `build`. Nunca fazem deploy nem chegam à VM.
- O workflow está em [`.github/workflows/backend-ci.yml`](../../.github/workflows/backend-ci.yml).

### Porquê um self-hosted runner

A VM está na rede interna da UA, onde o GitHub não consegue entrar (não há SSH a partir de fora). Por isso instalámos na VM um **GitHub Actions self-hosted runner**: um serviço que se liga ao GitHub (de dentro para fora), fica à espera de jobs e corre-os localmente. Só o job `deploy` usa este runner; tudo o que é pesado (compilar, testar, construir a imagem) corre nos runners do GitHub, porque a VM tem poucos recursos.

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
- **Deploys fazem-se pelo pipeline, não à mão.** Se precisares de voltar a publicar, volta a correr o workflow no GitHub (secção 6).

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

O job `deploy` escolhe este runner com `runs-on: [self-hosted, mober-vm]`.

A pasta `/home/gha` só pode ser aberta pelo `gha`. Para correr algo lá dentro, usa por exemplo `sudo -iu gha` ou `sudo bash -c 'cd /home/gha/actions-runner && ...'`.

---

## 4. Configuração no GitHub

| Onde | O quê |
| :--- | :--- |
| Settings → Actions → Runners | Runner `deti-tqs-16`, deve aparecer **Idle** (livre) ou **Active** (a correr um job). |
| Settings → Actions → General → Fork pull request workflows | **Require approval for all external contributors**: quem não é da organização Mober-TQS precisa de aprovação para correr workflows. Protege a VM de código vindo de forks. |
| Settings → Secrets and variables → Actions | `DB_PASSWORD` (password do Postgres de produção) e `MOBER_JWT_SECRET` (chave que assina os JWT; mínimo 32 bytes). `MOBER_ADMIN_EMAIL` e `MOBER_ADMIN_PASSWORD` (8 a 72 caracteres) criam o primeiro administrador no arranque, se o email ainda não existir; mudar a password depois não altera a conta. Nunca os coloques no código nem em mensagens. |
| Packages (organização) | Imagem `ghcr.io/mober-tqs/mober-backend`, com uma tag por commit (SHA) e `latest`. |
| Environments | `production`: o GitHub mostra aqui o histórico de deploys e o URL da aplicação. |

---

## 5. O que corre na VM

O deploy usa o [`docker-compose.yml`](../../docker-compose.yml) da raiz com o nome de projeto fixo `mober` e levanta apenas dois serviços:

| Container | Imagem | Porta | Notas |
| :--- | :--- | :--- | :--- |
| `mober-backend` | `ghcr.io/mober-tqs/mober-backend:<sha do commit>` | `8080` (pública na rede da UA) | Limite de 768 MB de RAM; reinicia sozinho. |
| `mober-database` | `postgres:17-alpine` | `5432` só em `127.0.0.1` | Dados no volume `mober_database-data`, que sobrevive aos deploys. |
| `mober-mqtt-broker` | `eclipse-mosquitto:2.0.22` | `1883` só em `127.0.0.1` | Sem autenticação, por isso não é exposto à rede. Limite de 64 MB. |
| `mober-telemetry-simulator` | `ghcr.io/mober-tqs/mober-simulator:<sha do commit>` | — | Faz de frota (não há bicicletas reais): publica a telemetria que o backend consome. Limite de 256 MB. |

### O que o job `deploy` faz, passo a passo

1. Faz checkout do commit (para ter o `docker-compose.yml`).
2. Faz login no GHCR com o token do próprio workflow.
3. `docker compose -p mober pull backend simulator` e `docker compose -p mober up -d --no-build database broker backend simulator`, com `IMAGE_TAG` igual ao SHA do commit e os secrets como variáveis de ambiente.
4. **Smoke test:** chama `http://localhost:8080/api/status` até 30 vezes, de 5 em 5 segundos. Se nunca responder `200`, o job falha e mostra os últimos logs do backend.
5. Apaga as imagens que já não estão em uso, para não encher o disco.

---

## 6. Tarefas comuns

Todos estes comandos correm na VM, depois de entrares por SSH.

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

**Voltar a publicar ou fazer rollback.** No GitHub, vai a Actions → Backend CI, abre a execução do commit que queres em produção e volta a correr só o job `deploy` (ícone de re-run ao lado do job). O job `deploy` usa sempre a imagem do commit dessa execução, por isso voltar a correr uma execução antiga repõe essa versão, sem recompilar nem voltar a testar.

---

## 7. Resolução de problemas

| Sintoma | O que verificar |
| :--- | :--- |
| O job `deploy` fica em *Waiting for a runner* | O runner está offline. Na VM, `sudo systemctl status actions.runner.Mober-TQS-Mober.deti-tqs-16.service`; se estiver parado, `sudo systemctl start ...` com o mesmo nome. |
| `denied` ao fazer pull da imagem | No GitHub, abre o pacote `mober-backend` → Package settings → Manage Actions access e dá acesso de leitura ao repositório `Mober`. |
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

## 8. Correr a mesma stack localmente

O `docker-compose.yml` também funciona na tua máquina. Sem `IMAGE_TAG` definido, o backend é construído a partir de `./backend`:

```bash
docker compose up -d --build database broker backend simulator
```

```bash
curl -i http://localhost:8080/api/status
```
