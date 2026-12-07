# Matchmaker Engine e Tolerância a Falhas

Esta seção descreve o componente `matchmaker-engine`: como ele forma as salas,
como contribui para o balanceamento de carga e, principalmente, o algoritmo de
tolerância a falhas (requisito 3 do enunciado), implementado pelo grupo. No
final estão os testes realizados, os resultados e as limitações conhecidas.

## 1. Papel da engine na arquitetura

O router recebe os jogadores por WebSocket e encaminha cada pedido de partida,
por gRPC, para uma engine. A engine guarda as filas, forma as salas de 5
jogadores e avisa os routers por um stream de eventos.

```
 jogadores ──WebSocket──> router ──gRPC (MatchmakingService)──> engine-0 / engine-1 / engine-2
                            ^                                       │
                            └──────── stream SubscribeEvents ───────┘
                                     (MatchFound)

 engine-i ──gRPC (PeerService: Replicate, Heartbeat)──> engine-(i+1)
```

Cada engine começa responsável por uma faixa de MMR:

| Engine   | Faixa (partição) | MMR        |
|----------|------------------|------------|
| engine-0 | PRATA (0)        | 0 – 999    |
| engine-1 | OURO (1)         | 1000 – 1999 |
| engine-2 | DIAMANTE (2)     | 2000+      |

A engine expõe dois contratos gRPC na mesma porta (9090):

- **`MatchmakingService`** (`matchmaking.proto`), usado pelo router:
  - `Enqueue` coloca o jogador na fila;
  - `GetLoad` informa a carga e o papel da engine em cada partição;
  - `SubscribeEvents` é um stream servidor → cliente por onde saem os eventos `MatchFound`.
- **`PeerService`** (`peer.proto`), usado só entre engines: `Replicate` e `Heartbeat`.

### Organização interna

| Classe | Responsabilidade |
|---|---|
| `PartitionQueue` | Fila de uma partição, ordenada por MMR, com índice por `ticket_id` (idempotência) e por jogador (um ticket ativo por jogador). |
| `MatchFinder` | Algoritmo de pareamento, uma função pura que não altera a fila. |
| `ReplicaGroup` | Conjunto de filas que um primário atende; é a unidade de replicação. Tem uma thread exclusiva de escrita (*single writer*). |
| `PrimaryReplicator` | Lado primário da replicação: copia as alterações para a backup e envia o heartbeat. |
| `BackupReplica` | Lado backup: aplica as cópias, detecta a falha do primário e se promove. |
| `EngineNode` | Estado da engine: o grupo próprio e a cópia de backup. Monta a resposta do `GetLoad` e publica os eventos. |
| `MatchmakingServiceImpl`, `PeerServiceImpl` | Adaptadores gRPC. |
| `ProtoMapper` | Tradução entre o domínio e as mensagens protobuf. O domínio não depende do gRPC. |

**Concorrência.** Todas as alterações das filas de um grupo rodam numa única
thread (`ScheduledExecutorService` com uma thread). As threads do gRPC entregam
o trabalho a ela e aguardam o resultado. A varredura de pareamento, o heartbeat
e a replicação também rodam nessa thread. Assim:

- não há condições de corrida entre um `Enqueue` e uma varredura, sem precisar de locks;
- as alterações chegam à backup na mesma ordem em que aconteceram no primário.

## 2. Pareamento

A cada 500 ms a engine varre suas filas. Para cada ticket, do mais antigo para
o mais novo (a "âncora"):

1. calcula a janela de MMR aceitável: ±50, aumentando 25 a cada 5 s de espera, até ±400;
2. pega os tickets dentro de `[mmr − janela, mmr + janela]`, em ordem de MMR;
3. entre os grupos de 5 tickets consecutivos que contêm a âncora, escolhe o de
   menor diferença entre o maior e o menor MMR.

Os tickets da sala saem da fila e a engine publica um `MatchFound` para todos
os routers inscritos. O evento leva a partição, a época do grupo e um
`event_id` único.

**Idempotência.** O router gera o `ticket_id` e o reenvia em caso de retry. Se
o ticket já está na fila, a engine responde `DUPLICATE` e o jogador não entra
duas vezes. Isso vale também depois de um failover, porque a backup já tem o
ticket.

## 3. Contribuição para o balanceamento de carga

O algoritmo de balanceamento (Bounded-Load Buckets) fica no router. A engine
fornece o que ele precisa:

- **Carga medida.** O `GetLoad` devolve `load_score` = total de tickets
  esperando nos grupos em que a engine é primária. É uma medida real, e não um
  valor fixo de configuração. A cópia de backup não entra na conta, porque não
  forma salas.
- **Papel por partição.** O `GetLoad` lista cada partição com o papel
  (`PRIMARY` ou `BACKUP`), a época e o tamanho da fila. Depois de um failover, a
  partição 0 aparece como `PRIMARY` na engine-1.
- **Filas lógicas para o transbordo.** A engine aceita tickets de qualquer
  partição. Quando o router desvia jogadores de uma faixa cheia para outra
  engine, esses tickets ficam numa fila separada, criada sob demanda. Como cada
  fila é ordenada por MMR, faixas diferentes nunca se misturam numa sala.

## 4. Tolerância a falhas: replicação primário-backup

### 4.1 Modelo de falhas

O algoritmo trata **falhas por parada** (*crash*) de uma engine: o processo
para de responder, seja porque o pod foi removido, o contêiner morreu ou o nó
caiu. Ele também trata o caso de um primário antigo que volta, ou que estava
apenas isolado na rede, e tenta continuar atuando: o **primário zumbi**. Não
são tratadas falhas bizantinas, nem duas falhas simultâneas no mesmo grupo
(ver Limitações).

### 4.2 Topologia em anel

As engines formam um anel. A engine *i* é **primária** do grupo *i* e guarda
uma **cópia (backup)** do grupo da engine anterior:

```
          replica para                replica para                replica para
 engine-0 ───────────────> engine-1 ───────────────> engine-2 ───────────────> engine-0
 primária do grupo 0       primária do grupo 1       primária do grupo 2
 backup do grupo 2         backup do grupo 0         backup do grupo 1
```

Com isso, cada engine é ao mesmo tempo primária de um grupo e backup de outro.
Nenhuma máquina fica ociosa apenas como reserva, e a perda de qualquer engine
tem uma substituta definida.

É a **replicação passiva** (primário-backup) descrita por Coulouris et al.
(cap. 18): só o primário processa os pedidos, e a backup apenas aplica as
alterações que recebe.

### 4.3 Replicação síncrona

Quando um `Enqueue` é aceito:

1. o primário coloca o ticket na fila local;
2. envia `Replicate(enqueue)` para a backup, com o ticket e a hora de entrada original;
3. espera a confirmação da backup (prazo de 500 ms);
4. só então responde ao router.

Portanto, **todo jogador que recebeu confirmação está em duas engines**.

Quando uma sala é formada, o primário remove os tickets localmente e envia
`Replicate(remove)` antes de publicar o `MatchFound`. Assim, se o primário
cair logo depois de publicar, a backup não forma de novo uma sala com os mesmos
jogadores.

A hora de entrada original vai junto na réplica. Assim, depois de um failover,
a janela de MMR de cada jogador continua do tamanho em que estava, sem voltar a
±50.

### 4.4 Detector de falhas por heartbeat

- O primário envia um `Heartbeat` para a backup a cada **500 ms**. Qualquer
  `Replicate` também conta como sinal de vida.
- A backup guarda a hora da última mensagem recebida e, a cada 500 ms,
  verifica há quanto tempo o primário está em silêncio.
- Se o silêncio passar de **2 s**, a backup considera que o primário falhou.

É um detector de falhas baseado em timeout, como discutido por Tanenbaum e van
Steen (cap. 8). Num sistema assíncrono ele pode errar: um primário lento pode
ser tomado como morto. Por isso existe a época, descrita a seguir. A backup só
se promove se já tiver ouvido o primário pelo menos uma vez. Isso evita
assumir um grupo vazio quando o cluster sobe e a backup fica pronta antes do
primário.

### 4.5 Promoção e época (fencing token)

Ao detectar a falha, a backup se promove:

1. incrementa a **época** do grupo (de 1 para 2);
2. passa a formar salas com os tickets que já tinha (nenhum jogador perde o lugar);
3. passa a aceitar `Enqueue` da partição do grupo;
4. aparece como `PRIMARY` no `GetLoad`.

A época funciona como número de mandato (*fencing token*). Ela vai em todas as
mensagens entre engines e em todos os eventos para o router. A backup recusa
qualquer mensagem com época menor que a sua e, depois de promovida, também com
época igual. A recusa informa a época atual e quem é o novo primário.

### 4.6 Primário zumbi

Uma engine que reinicia sobe com época 1 e **não começa atendendo**. Primeiro
ela envia um snapshot para a sua backup, perguntando se pode assumir o grupo:

- se a backup aceita, ela se torna primária;
- se a backup recusa, porque já assumiu com época 2, ela se **rebaixa**: apaga
  as filas e responde `NOT_PRIMARY` aos `Enqueue`, indicando o novo primário;
- se a backup não responde em 2 s (por exemplo, o cluster inteiro subindo), ela
  assume sozinha.

O mesmo vale para um primário que ficou isolado na rede. Assim que consegue
falar com a backup, recebe a recusa e se rebaixa. Se ele foi rebaixado no meio
de um `Enqueue`, desfaz a inserção e responde `NOT_PRIMARY`. Se foi no meio de
uma varredura, não publica a sala. Isso impede dois primários atendendo o mesmo
grupo (*split-brain*).

### 4.7 Falha da backup e ressincronização

Se a backup cai, o primário **continua atendendo sozinho**: nessa situação o
projeto prefere disponibilidade a consistência. O primário marca a backup como
fora de sincronia e para de enviar alterações avulsas. Quando a backup volta,
ela responde ao heartbeat com `needs_snapshot` (ou o primário percebe que
estava fora de sincronia) e o primário envia um `GroupSnapshot` com o grupo
inteiro. A partir daí a replicação síncrona recomeça.

### 4.8 Contrato entre engines (`peer.proto`)

```proto
service PeerService {
  rpc Replicate(ReplicateRequest) returns (PeerAck);  // enqueue | remove | snapshot
  rpc Heartbeat(HeartbeatRequest) returns (PeerAck);
}
// PeerAck: accepted, current_epoch, primary_engine_id, needs_snapshot
```

### 4.9 Resumo das decisões

| Decisão | Alternativa descartada | Motivo |
|---|---|---|
| Replicação síncrona antes do ack | Assíncrona | O jogador confirmado nunca se perde numa falha do primário; o custo é uma ida e volta de rede por `Enqueue`. |
| Anel (cada engine é primária e backup) | Réplica ociosa dedicada | Usa as 3 engines sem pods extras. |
| Replicação por operação + snapshot sob demanda | Snapshot a cada alteração | Mensagens pequenas no caso normal; o snapshot só é usado na ressincronização. |
| Época como fencing token | Confiar só no timeout | O timeout pode errar; a época garante que um primário antigo seja recusado. |
| Primário segue sozinho se a backup cai | Recusar pedidos | Prefere disponibilidade; a ressincronização recupera a redundância. |

## 5. Implantação

A imagem é construída pelo `matchmaker-engine/Dockerfile`, em dois estágios: um
com Maven, que compila, e outro só com o JRE e o jar com dependências.

```bash
docker build -f matchmaker-engine/Dockerfile -t matchmaking-engine:v1 .
```

A mesma imagem roda como qualquer engine. A configuração vem de variáveis de
ambiente:

| Variável | Padrão | Uso |
|---|---|---|
| `ENGINE_ID` | `engine-0` | Identidade da engine; o número define o grupo. |
| `ENGINE_PORTA` | `9090` | Porta do gRPC. |
| `CLUSTER_SIZE` | `3` | Tamanho do anel; com 1 não há replicação. |
| `PEER_ADDRESS_TEMPLATE` | `matchmaker-engine-%d:9090` | Endereço das engines (nome do Service no Kubernetes). |
| `BACKUP_ADDRESS` | derivado do template | Engine para onde replicar. |
| `HEARTBEAT_INTERVAL_MS` | `500` | Intervalo do heartbeat. |
| `FAILOVER_TIMEOUT_MS` | `2000` | Silêncio até a backup assumir. |
| `SCAN_INTERVAL_MS` | `500` | Intervalo da varredura de pareamento. |

No Kubernetes, cada engine é um Deployment com seu próprio Service
(`matchmaker-engine-0/1/2`). O endereço da backup é resolvido pelo DNS do
cluster, sem configuração extra.

## 6. Testes e resultados

### 6.1 Testes automatizados

`mvn -pl matchmaker-engine -am verify` executa **28 testes, todos passando**:

| Classe de teste | Testes | O que verifica |
|---|---|---|
| `MmrBandTest` | 3 | Limites das faixas de MMR e rejeição de MMR negativo. |
| `MatchmakingConfigTest` | 5 | Janela começa em ±50, cresce 25 a cada 5 s, para em ±400; configuração inválida é rejeitada. |
| `PartitionQueueTest` | 8 | Ordem por MMR, `DUPLICATE`, `ALREADY_QUEUED`, `ticket_id` reaproveitado por outro jogador é rejeitado, remoção. |
| `MatchFinderTest` | 7 | Menos de 5 não forma sala; escolhe o grupo de menor spread; janela cresce com a espera; jogador isolado não trava os outros; nenhum ticket em duas salas; não altera a fila. |
| `EngineServerTest` | 4 | Servidor gRPC real: 5 `Enqueue` geram um `MatchFound` no stream; retry vira `DUPLICATE`; `GetLoad` mede a carga; entrada inválida vira `INVALID_ARGUMENT`. |
| `FailoverTest` | 1 | Cenário completo de failover com duas engines reais (abaixo). |

**`FailoverTest`.** Sobe duas engines numa mesma máquina, em anel, com
heartbeat de 100 ms e timeout de 400 ms para o teste ser rápido. O roteiro:

1. 3 jogadores entram na engine-0. Logo após a resposta, o `GetLoad` da engine-1
   já mostra a partição 0 como `BACKUP` com 3 tickets, o que confirma a
   replicação síncrona.
2. A engine-0 é derrubada.
3. A engine-1 assume a partição 0 como `PRIMARY`, com época 2 e os 3 tickets.
4. Mais 2 jogadores entram na engine-1 e sai um `MatchFound` com os 5
   jogadores, com época 2. Nenhum jogador foi perdido.
5. A engine-0 volta zerada e passa a responder `NOT_PRIMARY` indicando a
   engine-1, ou seja, o zumbi se rebaixou.

O teste foi executado 6 vezes seguidas sem falhas.

Log da execução:

```
[engine-1] no heartbeat from engine-0 for 430 ms, taking over group 0 with epoch 2 (3 tickets kept)
[engine-1] match formed: group=0 epoch=2 partition=0 spread=11 players=[p-a0, p-a1, p-a2, p-b0, p-b1]
[engine-0] group 0 was taken over by engine-1 (epoch 2 > 1), stepping down
```

### 6.2 Failover com contêineres

As 3 engines foram executadas como contêineres Docker numa mesma rede, com os
mesmos nomes dos Services do Kubernetes e os tempos de produção (heartbeat de
500 ms, timeout de 2 s). A engine-0 foi morta com `docker kill` e foi medido o
tempo até a engine-1 registrar a promoção. Foram 5 rodadas:

| Rodada | Tempo da queda até a promoção | Silêncio detectado pela backup |
|---|---|---|
| 1 | 1821 ms | 2466 ms |
| 2 | 1865 ms | 2243 ms |
| 3 | 1976 ms | 2100 ms |
| 4 | 1976 ms | 2047 ms |
| 5 | 1970 ms | 2071 ms |
| **Média** | **1922 ms** | **2185 ms** |

O silêncio é contado a partir do último heartbeat recebido, que chegou até
500 ms antes da queda. Por isso o tempo medido a partir da queda fica um pouco
abaixo de 2 s. O pior caso teórico é timeout + intervalo de verificação, ou
seja, 2,5 s.

Na mesma execução também foi verificado:

- **Primário zumbi:** a engine-0, ao ser reiniciada, registrou
  `group 0 was taken over by engine-1 (epoch 2 > 1), stepping down`.
- **Falha e volta da backup:** a engine-2, cuja backup é a engine-0, registrou
  `backup matchmaker-engine-0:9090 unreachable (UNAVAILABLE), group 2 running without backup`
  durante a queda e, na volta,
  `backup matchmaker-engine-0:9090 is back` e
  `resynced with snapshot of group 2`.

### 6.3 Sistema completo no Kubernetes

**Ambiente:** k3s v1.35.5 via k3d, com 1 servidor e 2 agentes, numa máquina com 20
núcleos e 30 GB de RAM. Os manifests de `deploy/k8s/` foram aplicados com
`kubectl apply -k`:
- 3 engines, cada uma com Deployment e Service próprios;
- o router com 2 réplicas;
- os pods ficaram distribuídos entre os 3 nós.

O tráfego entrou por `kubectl port-forward svc/match-router 8080:8080` e os
jogadores foram simulados com os scripts k6 de `load-tests/`.

**Subida do cluster.** As 3 engines subiram juntas. Nenhuma backup estava pronta
nos primeiros 2 s, então cada engine assumiu o próprio grupo sozinha
(`not responding ... primary of group N without backup`). Segundos depois, as
três registraram `backup ... is back` e `resynced with snapshot`. Isso confirma o
caminho de ressincronização no cluster.

**Pareamento** (`load-tests/sala.js`, 5 jogadores por faixa):

| Faixa | Engine | Jogadores na fila | `READY_CHECK` recebidos |
|---|---|---|---|
| PRATA (MMR 500) | engine-0 | 5 | 5 |
| OURO (MMR 1400) | engine-1 | 5 | 5 |
| DIAMANTE (MMR 2100) | engine-2 | 5 | 5 |

**Carga e balanceamento** (`load-tests/carga.js`: 40 jogadores de OURO por
segundo durante 20 s):
- 801 jogadores entraram na fila, com 0 erros;
- a sessão WebSocket (conexão, JOIN e resposta `QUEUED`) levou 11,7 ms em média,
  com p95 de 14,8 ms;
- o router marcou a engine-1 como `CHEIO` e desviou 315 jogadores: 160 para a
  engine-0 e 155 para a engine-2;
- foram formadas 95 salas na engine-1, 29 na engine-0 e 30 na engine-2.

O balanceamento repartiu a faixa sobrecarregada entre as três engines.

**Failover** (roteiro da seção "Tolerância a falhas" do README):

1. Três jogadores de PRATA entraram (`load-tests/espera.js`) e receberam
   `QUEUED`.
2. A engine-0 foi derrubada com `kubectl scale deployment matchmaker-engine-0 --replicas=0`.
3. A engine-1 registrou
   `no heartbeat from engine-0 for 2275 ms, taking over group 0 with epoch 2 (3 tickets kept)`.
   Entre o comando e a promoção passaram **1896 ms**.
4. Mais dois jogadores de PRATA entraram. O router já direcionou a partição 0
   para a engine-1, que formou a sala
   `group=0 epoch=2 ... players=[esp1, esp2, esp3, novo1, novo2]`.
5. **Os cinco jogadores receberam o `READY_CHECK`, inclusive os três que
   entraram antes da queda.** As duas réplicas do router receberam o evento; só
   a que tinha a sessão de cada jogador o repassou.
6. A engine-0 voltou com `--replicas=1` e registrou
   `group 0 was taken over by engine-1 (epoch 2 > 1), stepping down`. A
   engine-2, cuja backup é a engine-0, ressincronizou com ela.

**Observação de operação.** Para repetir a demonstração do zero depois de um
failover, é preciso reiniciar também o router (`kubectl rollout restart deployment match-router`).
Caso contrário, o router mantém registrado que a engine-1 é a primária da
partição 0 com época 2, e as engines reiniciadas voltam com época 1.

## 7. Limitações

1. **Uma falha por vez.** Depois que a engine-1 assume o grupo 0, esse grupo
   fica sem backup. Se a engine-1 também cair, os tickets do grupo 0 se perdem.
2. **Sem failback.** A engine que volta fica rebaixada e não retoma o grupo
   original. O grupo continua na engine que assumiu.
3. **Reinício antes do timeout.** Se a engine reinicia e volta em menos de 2 s,
   antes de a backup se promover, ela envia um snapshot vazio com a mesma época
   e a backup o aceita. Nesse caso a fila daquele grupo se perde. Com
   `kubectl delete pod` o Deployment recria o pod rapidamente, o que torna esse
   caso possível. A correção prevista é a engine, ao subir, recuperar a fila a
   partir da backup em vez de enviar um snapshot vazio.
4. **Janela entre replicar e publicar.** Se o primário cair depois de replicar
   a saída de uma sala e antes de publicar o `MatchFound`, os 5 jogadores
   daquela sala não recebem o evento.
5. **Durante a detecção (até ~2,5 s)**, pedidos para a partição da engine caída
   são desviados pelo router para outra engine e entram numa fila de transbordo,
   separada da cópia do grupo.
6. **Fora do escopo desta entrega:** Ready Check com votação (RabbitMQ),
   persistência em PostgreSQL e empréstimo entre faixas. O detalhamento está no
   ADR-0010 e em `docs/relatorio/mudancas-em-relacao-a-proposta.md`.

## 8. Referências

- COULOURIS, G. et al. *Sistemas Distribuídos: Conceitos e Projeto*. 5. ed. Cap. 18 – Replicação (modelo passivo, primário-backup).
- TANENBAUM, A. S.; VAN STEEN, M. *Distributed Systems*. 4. ed. Cap. 8 – Tolerância a falhas (detecção de falhas, modelos de falha). Disponível em distributed-systems.net.
- gRPC Java – documentação oficial (server streaming, deadlines).
- Kubernetes – documentação de Deployments e Services.
