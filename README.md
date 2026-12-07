# matchmaking-distribuido

Sistema de matchmaking em tempo real para a disciplina de Sistemas Distribuídos (IFG), em dupla.

- **match-router** (Pessoa 1): borda WebSocket, faixas de MMR, balanceamento por carga e transbordo.
- **matchmaker-engine** (Pessoa 2): fila por partição, pareamento em salas de 5, replicação primário-backup em anel, failover por época e eventos para os routers.

## Arquitetura

- **Jogador ↔ router**: WebSocket em `/ws/matchmaking`, mensagens JSON (`JOIN`, `QUEUED`, `ERRO`, `READY_CHECK`).
- **Router ↔ engine**: gRPC com o contrato `contracts/src/main/proto/matchmaking.proto`.
- **Engine ↔ engine**: gRPC com `contracts/src/main/proto/peer.proto` (replicação e heartbeat).
- **Faixas de MMR**: PRATA (0–999, partição 0, engine-0), OURO (1000–1999, partição 1, engine-1), DIAMANTE (2000+, partição 2, engine-2).
- **Balanceamento**: o router consulta `GetLoad` de cada engine a cada 500 ms. Se o engine primário de uma faixa estiver acima de 1,25× a média e existir outro engine com carga menor, novos jogadores dessa faixa são desviados (transbordo). O primário de cada partição é lido do `role` e da `epoch` do `GetLoad`.
- **Failover**: a backup de cada grupo (engine anterior no anel) detecta a falta de heartbeat após 2 s, assume o grupo com época + 1 e mantém os tickets.

As decisões estão em `docs/adr/` (ADR-0001 a ADR-0009).

## Estrutura

```
contracts/            contratos .proto e classes gRPC geradas
matchmaker-engine/    engine (domínio, pareamento, fila, servidor, replicação)
match-router/         router WebSocket, balanceamento, cliente gRPC
engine-adapter/       versão mínima de adaptador (histórico; não é usada na integração)
load-tests/join.js    teste de carga com k6
deploy/k8s/           manifests Kubernetes (Kustomize)
```

## Pré-requisitos

- JDK 21 e Maven 3.9+
- k6 (somente para o teste de carga)
- Portas livres: 8080 (router) e 9090, 9091, 9092 (engines)

## Build

Na raiz do projeto:

```
mvn -q -DskipTests package
```

Gera:
- `matchmaker-engine/target/matchmaker-engine-1.0-SNAPSHOT-all.jar`
- `match-router/target/match-router-1.0-SNAPSHOT.jar`

Testes unitários:

```
mvn -q -pl matchmaker-engine test
mvn -q -pl match-router test
```

## Execução local (router + três engines)

Use o `cmd` do Windows (ou o shell equivalente em Linux/macOS). Cada engine roda em uma janela própria; as variáveis precisam estar definidas na mesma janela do `java`.

**engine-0 (porta 9090)**
```
set ENGINE_ID=engine-0
set ENGINE_PORTA=9090
set CLUSTER_SIZE=3
set BACKUP_ADDRESS=localhost:9091
java -jar matchmaker-engine\target\matchmaker-engine-1.0-SNAPSHOT-all.jar
```

**engine-1 (porta 9091)**
```
set ENGINE_ID=engine-1
set ENGINE_PORTA=9091
set CLUSTER_SIZE=3
set BACKUP_ADDRESS=localhost:9092
java -jar matchmaker-engine\target\matchmaker-engine-1.0-SNAPSHOT-all.jar
```

**engine-2 (porta 9092)**
```
set ENGINE_ID=engine-2
set ENGINE_PORTA=9092
set CLUSTER_SIZE=3
set BACKUP_ADDRESS=localhost:9090
java -jar matchmaker-engine\target\matchmaker-engine-1.0-SNAPSHOT-all.jar
```

Suba na ordem engine-0, engine-1, engine-2, esperando cada um mostrar `listening on port`. Alguns segundos depois, cada engine deve logar `backup ... confirmed, primary of group N`.

**Router (quarta janela)**
```
set ENGINES=engine-0=localhost:9090,engine-1=localhost:9091,engine-2=localhost:9092
set ENGINE_POLL=localhost:9090,localhost:9091,localhost:9092
java -cp "match-router\target\match-router-1.0-SNAPSHOT.jar" br.edu.ifg.matchmaking.router.RouterApplication
```

Esperado: `engines configurados: [engine-0, engine-1, engine-2]` e linhas `analise carga ...` a cada 2 s.

## Testes

### JOIN manual (WebSocket)

Conecte em `ws://localhost:8080/ws/matchmaking` e envie:

```json
{"type":"JOIN","playerId":"b1","mmr":1400,"region":"br-sp","ts":1700000000000}
```

Resposta esperada: `{"type":"QUEUED","playerId":"b1","tier":"OURO"}`.

Cada conexão aceita um único `playerId`. Para outro jogador, abra outra conexão.

### Balanceamento e transbordo

Com carga na faixa OURO, o engine-1 fica `CHEIO` na análise e novos JOINs desviam:

```
transbordo faixa=OURO de engine-1 para engine-0
```

### Teste de carga (k6)

Com o router e os engines de pé, na raiz:

```
k6 run load-tests\join.js
```

O script envia 200 JOINs (20 conexões simultâneas) com MMR entre 1200 e 1799. Esperado no resumo: `jogadores_queued` próximo de 200 e `erros_join` em zero.

### Failover

1. Feche a janela do engine-2 (Ctrl+C).
2. No engine-0 deve aparecer: `no heartbeat from engine-2 ... taking over group 2 with epoch 2`.
3. No router, quando a conexão de eventos cair: `stream de eventos caiu ...; reassinando em 1 s`.
4. Envie um JOIN de DIAMANTE (MMR 2100):
   ```json
   {"type":"JOIN","playerId":"d1","mmr":2100,"region":"br-sp","ts":1700000000000}
   ```
   Esperado: `{"type":"QUEUED","playerId":"d1","tier":"DIAMANTE"}`. No router, o desvio pode aparecer como `transbordo faixa=DIAMANTE de engine-0 para engine-1`.

### Eventos de sala

Quando cinco jogadores são pareados, o engine loga `match formed: group=... players=[...]` e o router loga `evento recebido: match ...`.

## O que os logs devem mostrar

| Onde | Mensagem | Significado |
|---|---|---|
| engine | `listening on port N` | servidor gRPC no ar |
| engine | `backup ... confirmed, primary of group N` | replicação com a backup confirmada |
| engine | `match formed: group=...` | sala de 5 formada |
| engine | `taking over group N with epoch E` | failover: backup assumiu o grupo |
| router | `engines configurados: [...]` | mapa de engines lido |
| router | `analise carga media=... ` | estado de carga (NORMAL, LEVE, CHEIO) |
| router | `transbordo faixa=... de X para Y` | novo jogador desviado por carga |
| router | `evento recebido: match ...` | evento de sala recebido do engine |
| router | `stream de eventos caiu ...; reassinando` | reassinatura automática |

## Limitações conhecidas

- O engine não loga cada `Enqueue` por jogador; a confirmação de entrada na fila é o `QUEUED` do router, e depois `match formed` quando a sala é formada.
- O router descobre a troca de primário pelo próximo `GetLoad` (até 500 ms de atraso).
- O fallback em `NOT_PRIMARY` só ocorre durante uma transição de primário.
- Com fila esparsa, a janela de pareamento aceita grupos de MMR mais espalhado (ADR-0009: a janela cresce com o tempo de espera).
- Não há Ready Check completo (aceite, recusa e penalidade) integrado ao router nesta versão; o router só encaminha o `READY_CHECK` quando recebe `MatchFound`.
- `engine-adapter/` é uma versão mínima usada durante o desenvolvimento, não faz parte da integração final.

## Kubernetes

Os manifests em `deploy/k8s/` foram validados com o engine falso. Eles ainda não foram atualizados para a engine real (ENGINE_ID por pod, Services por engine); isso é trabalho pendente.
