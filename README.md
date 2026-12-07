# matchmaking-distribuido

Sistema de matchmaking em tempo real para a disciplina de Sistemas Distribuídos (IFG), feito em dupla.

- **match-router** (Pessoa 1): borda WebSocket, faixas de MMR, balanceamento por carga e transbordo.
- **matchmaker-engine** (Pessoa 2): fila por partição, pareamento em salas de 5, replicação primário-backup em anel, failover por época e eventos para os routers.

## Arquitetura

```
 jogadores ──WebSocket──> match-router ──gRPC (MatchmakingService)──> engine-0 / engine-1 / engine-2
                               ^                                          │
                               └───────── stream SubscribeEvents ─────────┘  (MatchFound)

 engine-i ──gRPC (PeerService: Replicate, Heartbeat)──> engine-(i+1)   (anel de replicação)
```

- **Jogador ↔ router**: WebSocket em `/ws/matchmaking`, mensagens JSON (`JOIN`, `QUEUED`, `ERRO`, `READY_CHECK`).
- **Router ↔ engine**: gRPC, contrato `contracts/src/main/proto/matchmaking.proto`.
- **Engine ↔ engine**: gRPC, contrato `contracts/src/main/proto/peer.proto` (replicação e heartbeat).
- **Faixas de MMR**:

  | Faixa | MMR | Partição | Engine primária |
  |---|---|---|---|
  | PRATA | 0–999 | 0 | engine-0 |
  | OURO | 1000–1999 | 1 | engine-1 |
  | DIAMANTE | 2000+ | 2 | engine-2 |

- **Balanceamento (Bounded-Load Buckets, no router)**:
  - o router consulta o `GetLoad` de cada engine a cada 500 ms; a carga é medida, igual ao número de tickets na fila;
  - se a primária de uma faixa estiver acima de 1,25 × a média, com pelo menos 10 jogadores na fila, e existir uma engine mais leve, os novos jogadores da faixa são desviados para ela (transbordo);
  - uma engine que não responde ao `GetLoad` por 2 s sai do balanceamento;
  - o primário de cada partição é lido do `role` e da `epoch` informados pelo `GetLoad`.
- **Tolerância a falhas (primário-backup, na engine)**:
  - cada engine é primária do seu grupo e backup do grupo da engine anterior no anel;
  - todo `Enqueue` é replicado na backup antes da resposta ao router;
  - a primária envia heartbeat a cada 500 ms; depois de 2 s sem heartbeat, a backup assume o grupo com época + 1 e mantém os tickets;
  - um primário antigo que volta vê a época maior e se rebaixa.
- **Router**: assina os eventos de todas as engines e, se uma engine responder `UNAVAILABLE` ou `NOT_PRIMARY`, tenta a próxima.

Documentação:
- decisões de projeto: `docs/adr/` (ADR-0001 a ADR-0009);
- proposta: `docs/one-pager.md`;
- relatório: `docs/relatorio/`.

## Estrutura

```
contracts/            contratos .proto e classes gRPC geradas
matchmaker-engine/    engine (domínio, pareamento, fila, servidor gRPC, replicação) + Dockerfile
match-router/         router WebSocket, balanceamento, cliente gRPC + Dockerfile
engine-adapter/       adaptador mínimo usado durante o desenvolvimento (não faz parte da integração)
load-tests/           scripts k6 (sala.js, espera.js, carga.js, join.js)
deploy/k8s/           manifests Kubernetes (Kustomize)
docs/                 ADRs, proposta e relatório
```

## Pré-requisitos

- JDK 21 e Maven 3.9+
- k6, para os testes com jogadores simulados
- Docker e um cluster Kubernetes (k3d, Docker Desktop com Kubernetes, minikube ou k3s), para a implantação no VIM
- Portas livres na execução local: 8080 (router) e 9090, 9091, 9092 (engines)

## Build e testes

Na raiz do projeto, para gerar os jars:

```bash
mvn -q -DskipTests package
```

São gerados:
- `matchmaker-engine/target/matchmaker-engine-1.0-SNAPSHOT-all.jar`
- `match-router/target/match-router-1.0-SNAPSHOT.jar`

Para rodar todos os testes automatizados (engine: 28, incluindo o `FailoverTest` com duas engines reais; router: 21):

```bash
mvn -q verify
```

## Execução no Kubernetes (VIM)

### 1. Construir as imagens

Na raiz do projeto:

```bash
docker build -f matchmaker-engine/Dockerfile -t matchmaking-engine:v1 .
```

```bash
docker build -f match-router/Dockerfile -t matchmaking-router:latest .
```

No Docker Desktop as imagens já ficam visíveis para o cluster. No minikube, carregue as imagens com
`minikube image load matchmaking-engine:v1` e `minikube image load matchmaking-router:latest`.

No Linux, o jeito mais simples de ter um cluster é o **k3d**, que roda o k3s dentro de containers Docker e não exige sudo. Os comandos abaixo criam um cluster com 1 servidor e 2 agentes, sem o traefik:

```bash
k3d cluster create matchmaking --agents 2 --k3s-arg "--disable=traefik@server:0" --wait
```

```bash
k3d image import matchmaking-engine:v1 matchmaking-router:latest -c matchmaking
```

Para apagar o cluster depois da demonstração, use `k3d cluster delete matchmaking`.

### 2. Subir o cluster

```bash
kubectl apply -k deploy/k8s
```

```bash
kubectl get pods -w
```

São criados:
- 3 Deployments de engine (`matchmaker-engine-0/1/2`), cada um com seu Service. O nome do Service é o endereço que as outras engines usam para replicar;
- o Deployment do router (2 réplicas), com Service e Ingress.

Cada engine deve logar `backup matchmaker-engine-N:9090 confirmed, primary of group N`:

```bash
kubectl logs deploy/matchmaker-engine-0
```

### 3. Expor o router

```bash
kubectl port-forward svc/match-router 8080:8080
```

O WebSocket fica em `ws://localhost:8080/ws/matchmaking`, que é o endereço usado pelos scripts k6.

## Execução local (sem Kubernetes)

Cada engine roda num terminal próprio.

**Linux/macOS:**

```bash
ENGINE_ID=engine-0 ENGINE_PORTA=9090 BACKUP_ADDRESS=localhost:9091 java -jar matchmaker-engine/target/matchmaker-engine-1.0-SNAPSHOT-all.jar
```

```bash
ENGINE_ID=engine-1 ENGINE_PORTA=9091 BACKUP_ADDRESS=localhost:9092 java -jar matchmaker-engine/target/matchmaker-engine-1.0-SNAPSHOT-all.jar
```

```bash
ENGINE_ID=engine-2 ENGINE_PORTA=9092 BACKUP_ADDRESS=localhost:9090 java -jar matchmaker-engine/target/matchmaker-engine-1.0-SNAPSHOT-all.jar
```

```bash
ENGINES=engine-0=localhost:9090,engine-1=localhost:9091,engine-2=localhost:9092 ENGINE_POLL=localhost:9090,localhost:9091,localhost:9092 java -cp match-router/target/match-router-1.0-SNAPSHOT.jar br.edu.ifg.matchmaking.router.RouterApplication
```

**Windows (cmd).** As variáveis precisam ser definidas na mesma janela do `java`. Exemplo da engine-0:

```
set ENGINE_ID=engine-0
set ENGINE_PORTA=9090
set BACKUP_ADDRESS=localhost:9091
java -jar matchmaker-engine\target\matchmaker-engine-1.0-SNAPSHOT-all.jar
```

As engines 1 e 2 seguem o mesmo padrão: portas 9091 e 9092, `BACKUP_ADDRESS` 9092 e 9090. Para o router:

```
set ENGINES=engine-0=localhost:9090,engine-1=localhost:9091,engine-2=localhost:9092
set ENGINE_POLL=localhost:9090,localhost:9091,localhost:9092
java -cp "match-router\target\match-router-1.0-SNAPSHOT.jar" br.edu.ifg.matchmaking.router.RouterApplication
```

O que deve aparecer nos logs:
- nas engines: `listening on port ...` e, logo depois, `backup ... confirmed, primary of group N`;
- no router: `engines configurados: [...]`.

Na execução local, para derrubar uma engine basta fechar o terminal dela (Ctrl+C).

### Variáveis de ambiente da engine

| Variável | Padrão | Uso |
|---|---|---|
| `ENGINE_ID` | `engine-0` | Identidade da engine; o número define o grupo e a partição de casa |
| `ENGINE_PORTA` | `9090` | Porta do gRPC (router e engines usam a mesma) |
| `CLUSTER_SIZE` | `3` | Tamanho do anel; com 1 não há replicação |
| `BACKUP_ADDRESS` | `matchmaker-engine-(N+1):9090` | Engine que guarda a cópia deste grupo |
| `HEARTBEAT_INTERVAL_MS` | `500` | Intervalo do heartbeat |
| `FAILOVER_TIMEOUT_MS` | `2000` | Silêncio até a backup assumir |
| `SCAN_INTERVAL_MS` | `500` | Intervalo da varredura de pareamento |

## Roteiro de testes / demonstração

Os comandos abaixo valem para o Kubernetes. Na execução local, troque o `kubectl scale` por fechar ou reabrir o terminal da engine.

Para acompanhar os logs, deixe um terminal aberto para cada engine e um para o router:

```bash
kubectl logs -f deploy/matchmaker-engine-0
```

```bash
kubectl logs -f -l app=match-router --prefix
```

### 1. Pareamento

Cinco jogadores de PRATA ficam conectados até receber o `READY_CHECK`:

```bash
k6 run -e MMR=500 -e PREFIX=prata load-tests/sala.js
```

Esperado:
- no k6: `ready_check: 5`;
- na engine-0: `match formed: group=0 epoch=1 partition=0 ... players=[prata1, ..., prata5]`.

Para as outras faixas, use `-e MMR=1400` (OURO, engine-1) ou `-e MMR=2100` (DIAMANTE, engine-2).

### 2. Balanceamento de carga

Chegam 40 jogadores de OURO por segundo durante 20 s:

```bash
k6 run load-tests/carga.js
```

Esperado:
- no router: `analise carga ... engine-1 score=... CHEIO` e `transbordo faixa=OURO de engine-1 para engine-0` (ou `engine-2`);
- no k6: `erros_join` igual a 0;
- salas formadas nas três engines.

Num teste de referência:

| Engine | Jogadores recebidos | Salas formadas |
|---|---|---|
| engine-1 (primária da OURO) | 461 | 88 |
| engine-0 (transbordo) | 220 | 41 |
| engine-2 (transbordo) | 120 | 21 |

O teste de carga deixa jogadores sem par nas filas. Antes do teste de failover, reinicie as engines e o router. Rode um comando de cada vez e espere os pods antigos sumirem antes do segundo:

```bash
kubectl scale deployment matchmaker-engine-0 matchmaker-engine-1 matchmaker-engine-2 --replicas=0
```

```bash
kubectl scale deployment matchmaker-engine-0 matchmaker-engine-1 matchmaker-engine-2 --replicas=1
```

```bash
kubectl rollout restart deployment match-router
```

Espere todos os pods ficarem `Running` e as engines logarem `confirmed` ou `resynced`. Depois, reinicie o `kubectl port-forward`, porque a conexão antiga apontava para um pod do router que não existe mais.

O router também precisa ser reiniciado para repetir o failover: ele guarda a época mais alta de cada partição, e as engines reiniciadas voltam com época 1.

### 3. Tolerância a falhas

1. Num terminal, deixe três jogadores de PRATA esperando (uma sala precisa de 5; eles ficam conectados até 60 s):
   ```bash
   k6 run load-tests/espera.js
   ```
2. Derrube a engine-0:
   ```bash
   kubectl scale deployment matchmaker-engine-0 --replicas=0
   ```
   Em cerca de 2 s, a engine-1 loga `no heartbeat from engine-0 for ... ms, taking over group 0 with epoch 2 (3 tickets kept)`.
3. Entram mais dois jogadores de PRATA:
   ```bash
   k6 run -e MMR=703 -e PREFIX=novo --vus 2 --iterations 2 load-tests/sala.js
   ```
   Esperado:
   - na engine-1: `match formed: group=0 epoch=2 ... players=[esp1, esp2, esp3, novo1, novo2]`;
   - os cinco jogadores recebem o `READY_CHECK`, inclusive os três que entraram antes da queda.
4. Traga a engine-0 de volta (primário zumbi):
   ```bash
   kubectl scale deployment matchmaker-engine-0 --replicas=1
   ```
   Esperado:
   - na engine-0: `group 0 was taken over by engine-1 (epoch 2 > 1), stepping down`;
   - na engine-2, cuja backup é a engine-0: `backup ... is back` e `resynced with snapshot of group 2`.

Use `kubectl scale` e não `kubectl delete pod`: o Deployment recria o pod em menos de 2 s, antes de a backup assumir, e a fila daquele grupo se perde (ver limitações).

## O que os logs mostram

| Onde | Mensagem | Significado |
|---|---|---|
| engine | `listening on port N (primary of group N, backup of group M ...)` | Servidor gRPC no ar e posição no anel |
| engine | `backup ... confirmed, primary of group N` | Replicação com a backup confirmada |
| engine | `match formed: group=... epoch=...` | Sala de 5 formada |
| engine | `backup ... unreachable ... running without backup` | A backup caiu; o primário segue sozinho |
| engine | `taking over group N with epoch E` | Failover: a backup assumiu o grupo |
| engine | `... stepping down` | Primário antigo voltou, viu a época maior e se rebaixou |
| engine | `backup ... resynced with snapshot` | A backup voltou e recebeu o grupo inteiro |
| router | `analise carga media=...` | Estado de carga (NORMAL, LEVE, CHEIO) |
| router | `transbordo faixa=... de X para Y` | Novo jogador desviado por carga |
| router | `falha em X (...); tentando outro` | Engine indisponível; o jogador foi para outra |
| router | `evento recebido: match ...` | Evento de sala recebido de uma engine |
| router | `stream de eventos caiu ...; reassinando em 1 s` | Reassinatura automática dos eventos |

## Limitações conhecidas

- **Uma falha por vez.** O grupo assumido fica sem backup até o fim da execução.
- **Sem failback.** A engine que volta fica rebaixada e o grupo continua na engine que assumiu. O router ainda pode escolher a engine rebaixada como destino de transbordo; ela responde `NOT_PRIMARY` e o jogador vai para a próxima engine.
- **Reinício antes do timeout.** Se uma engine volta em menos de 2 s, antes de a backup se promover, a fila do grupo se perde. Por isso a demonstração usa `kubectl scale` em vez de `kubectl delete pod`.
- O router descobre a troca de primário pelo próximo `GetLoad`, com até 500 ms de atraso.
- Não há Ready Check completo (aceite, recusa e penalidade): o router só envia o `READY_CHECK` quando recebe o `MatchFound`.
- Ficaram fora desta entrega: persistência em PostgreSQL, Ready Check com RabbitMQ e empréstimo entre faixas (ver ADRs).
