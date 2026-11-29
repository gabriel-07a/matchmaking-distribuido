# matchmaking-distribuido

Sistema de matchmaking em tempo real para a disciplina de Sistemas Distribuídos (IFG). O grupo tem duas partes: o **match-router** (borda, balanceamento e infraestrutura, Pessoa 1) e o **matchmaker-engine** (fila, replicação, tolerância a falhas e Ready Check, Pessoa 2).

## Arquitetura resumida

- **Jogador ↔ router**: WebSocket em `/ws/matchmaking`, mensagens JSON.
- **Router ↔ engine**: gRPC com o contrato `contracts/src/main/proto/matchmaking.proto`.
- **Ingress**: ingress-nginx, com timeouts de WebSocket de 3600 s.
- **Kubernetes**: manifests em `deploy/k8s/` (Kustomize).

As decisões estão em `docs/adr/` (ADR-0001 a ADR-0009).

## Pré-requisitos

- Java 21 (JDK) e Maven 3.9+
- Docker Desktop, com **Enable Kubernetes** ativado
- kubectl (vem com o Docker Desktop)
- k6 (para o teste de carga)

## 1. Compilar e testar

Na raiz do projeto:

```
mvn clean test
```

Esperado: `Tests run: 16, Failures: 0, Errors: 0` e `BUILD SUCCESS`.

## 2. Confirmar o cluster

```
kubectl config use-context docker-desktop
kubectl get nodes
```

O nó `desktop-control-plane` deve estar `Ready`.

## 3. Instalar o ingress-nginx

```
kubectl apply -f https://kind.sigs.k8s.io/examples/ingress/deploy-ingress-nginx.yaml
kubectl wait --namespace ingress-nginx --for=condition=ready pod --selector=app.kubernetes.io/component=controller --timeout=180s
```

## 4. Construir as imagens

Na raiz do projeto (o ponto final é o contexto de build):

```
docker build -f match-router/Dockerfile -t matchmaking-router:latest .
docker build -f match-router/Dockerfile.engine-falso -t matchmaking-engine-falso:v2 .
```

A tag do engine falso é `v2` porque o Kubernetes não recarrega uma tag `latest` já usada. Para uma nova versão, use `v3`, `v4` e assim por diante, e atualize `deploy/k8s/engine-falso.yaml`.

## 5. Aplicar os manifests

```
kubectl apply -k deploy/k8s
kubectl get pods
```

Os três pods (`match-router` ×2 e `matchmaker-engine`) devem estar `1/1 Running`.

## 6. Acessar pelo Ingress

Em um terminal, deixe o encaminhamento ativo:

```
kubectl port-forward -n ingress-nginx service/ingress-nginx-controller 8095:80
```

Em outro terminal, ou no cliente WebSocket de sua preferência (Insomnia), conecte em:

```
ws://localhost:8095/ws/matchmaking
```

Envie um JOIN:

```json
{"type":"JOIN","playerId":"p1","mmr":1400,"region":"br-sp","ts":1700000000000}
```

Resposta esperada: `{"type":"QUEUED","playerId":"p1","tier":"OURO"}`.

### Faixas de MMR

| Tier | MMR | Engine primário |
|---|---|---|
| PRATA | 0 a 999 | engine-0 |
| OURO | 1000 a 1999 | engine-1 |
| DIAMANTE | 2000 em diante | engine-2 |

MMR negativo responde `ERRO`, e o JSON sem o campo `type` também.

### Casos especiais do engine falso

O engine falso responde pelo `playerId`:

| playerId | Resposta do engine | Resposta do router |
|---|---|---|
| qualquer outro | ACCEPTED | QUEUED |
| `dup` | DUPLICATE | QUEUED |
| `np` | NOT_PRIMARY | ERRO |
| `aq` | ALREADY_QUEUED | ERRO |
| `em` | IN_MATCH | ERRO |
| `pen` | PENALIZED | ERRO |

Uma conexão só aceita um `playerId`. Para testar outro, feche a conexão e abra uma nova.

## 7. Teste de carga com k6

Com o `port-forward` do passo 6 ativo, na raiz do projeto:

```
k6 run load-tests/join.js
```

O script abre 200 conexões, com 20 simultâneas, e envia um JOIN por conexão com MMR entre 1200 e 1799 (faixa OURO).

Resultado de referência (ambiente de desenvolvimento):
- `jogadores_queued`: 200
- `erros_join`: 0
- `checks_succeeded`: 100%

## 8. Verificar o fluxo no engine

```
kubectl logs deployment/matchmaker-engine | Select-String "enqueue playerId"
```

Cada JOIN aceito aparece como `enqueue playerId=... -> ENQUEUE_STATUS_ACCEPTED`.

## Como plugar o engine real

O router só conhece o contrato gRPC e um endereço. Para trocar o engine falso pelo engine real:

1. **Substituir a imagem**: em `deploy/k8s/engine-falso.yaml`, troque `matchmaking-engine-falso:v2` pela imagem do engine real, que deve expor o serviço `MatchmakingService` na porta 9090.
2. **Manter o nome do Service**: o router procura `matchmaker-engine:9090` dentro do cluster. Se o engine real usar outro nome, troque também a variável `ENGINE_ADDRESS` em `deploy/k8s/router-deployment.yaml`.
3. **Não mexer no router**: o router só usa a interface gerada pelo `.proto`. Se o engine real implementar o mesmo contrato, nenhuma linha de código do router muda.

Se o engine real mudar o contrato (nomes de campo ou números), o build do router quebra na compilação, e isso é intencional: o erro aparece antes da apresentação.

## Limitações conhecidas

- **Balanceamento dinâmico**: o router consulta a carga dos engines a cada 500 ms (`PollerCarga`), mas o mapa de faixas ainda não muda. O algoritmo (`BoundedLoadBuckets`) está implementado e testado em JUnit.
- **Engine falso**: não tem fila real, replicação, failover nem Ready Check com RabbitMQ. Esses são da engine da Pessoa 2.
- **Cluster de um nó**: o Kubernetes do Docker Desktop tem um único nó. A arquitetura do ADR-0002 prevê 1 servidor + 2 agentes, e os manifests são portáveis para isso.
- **Acesso por port-forward**: o passo 6 usa `port-forward` do controlador do Ingress, porque o kind do Docker Desktop não expõe a porta 80 diretamente.
- **Tela da demo e Grafana**: fora do escopo da disciplina(espero que dê tempo).
- 
