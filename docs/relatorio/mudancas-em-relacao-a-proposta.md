# O que mudou em relação à proposta

A proposta (`docs/one-pager.md`) e os ADRs 0001 a 0009 descrevem o sistema completo. Esta seção registra o que foi entregue, o que foi simplificado e o que ficou para depois. A decisão está no ADR-0010.

## Critério

Com o prazo de entrega, a prioridade foram os quatro requisitos do edital:

1. middleware justificado;
2. VIM;
3. algoritmo de tolerância a falhas implementado pelo grupo;
4. algoritmo de balanceamento de carga implementado pelo grupo.

O que não sustenta nenhum desses requisitos foi adiado. O que sustenta, mas era caro de construir, foi simplificado.

## Middleware: só gRPC, sem RabbitMQ

A proposta usava dois middlewares:
- **gRPC**, para as chamadas síncronas entre router e engine;
- **RabbitMQ**, para os eventos assíncronos (Ready Check com timer, resultados das partidas, penalidades).

O RabbitMQ não foi implantado. Toda a comunicação entre processos ficou no gRPC:

| Comunicação | Como foi feita |
|---|---|
| Jogador → router | WebSocket |
| Router → engine | gRPC unário: `Enqueue` e `GetLoad` |
| Engine → router | stream gRPC `SubscribeEvents`, que entrega o `MatchFound` |
| Engine → engine | `PeerService`, com `Replicate` e `Heartbeat` |

O requisito 1 continua atendido. A justificativa do gRPC (ADR-0001) não depende do RabbitMQ:
- contrato tipado em `.proto`, compartilhado pelos dois módulos;
- HTTP/2 com streams, usado para enviar os eventos ao router;
- deadlines por chamada, que a tolerância a falhas usa para detectar a queda de um peer.

A parte do RabbitMQ que fica de fora é a do **Ready Check com votação**: aceitar ou recusar a partida, um timer de 15 s com TTL e DLX, e a penalidade para quem recusa. Na entrega, quando a sala se forma, o router envia o `READY_CHECK` aos cinco jogadores, e a demonstração termina aí.

## VIM

Manteve-se o Kubernetes (k3s), como decidido no ADR-0002, com estas simplificações:

| Planejado | Entregue |
|---|---|
| StatefulSet com headless Service para as engines | Um Deployment e um Service por engine. A identidade vem do `ENGINE_ID`, e cada Service aponta para um único pod. |
| HPA para o router, PodDisruptionBudget, anti-affinity | Não usados. Os recursos do VIM usados são Deployments, Services, réplicas (2 para o router) e readiness probes. |
| Prometheus e Grafana | Não usados. As métricas vêm dos logs e do k6. |

Os testes rodaram num cluster k3s de 3 nós, criado com k3d (ver seção 6.3 do relatório da engine).

## Balanceamento de carga

O algoritmo Bounded-Load Buckets foi implementado no router com três mudanças:

1. **Medida de carga.** A proposta previa uma nota que combinava a fila, o p95 da varredura e a CPU. Na entrega, a carga é o número de tickets esperando, informado pela engine no `GetLoad`.
2. **Forma do desvio.** A proposta previa dividir o intervalo de MMR na mediana. Na entrega, a engine sobrecarregada (carga acima de 1,25× a média) passa a desviar os novos jogadores da faixa para a engine mais leve, que os guarda numa fila separada. As faixas não se misturam.
3. **Carga mínima.** O desvio só acontece com pelo menos 10 jogadores na fila. Sem esse mínimo, poucos jogadores eram espalhados entre engines e nenhuma juntava 5 para formar uma sala.

O empréstimo de tickets entre engines (ADR-0006) foi adiado. Por isso, jogadores da mesma faixa que estão em engines diferentes não são pareados entre si.

## Tolerância a falhas

A tolerância a falhas foi a parte mais próxima da proposta: replicação primário-backup síncrona em anel, heartbeat, promoção da backup com época e rebaixamento do primário que volta. Houve duas diferenças:

- **Sem número de sequência no log de replicação.** Cada grupo tem uma única thread que aplica as operações, uma por vez, e só confirma ao cliente depois que a backup confirmou. Isso já garante a ordem. Uma backup que reinicia recebe um snapshot completo da fila.
- **Sem failback.** A engine que volta depois de uma falha se rebaixa e fica sem papel no grupo que perdeu. Para voltar a ser primária, ela precisaria receber o estado no sentido inverso, o que não foi feito.

## Adiado

- PostgreSQL, com o histórico de partidas e as penalidades (ADR-0008). Não há persistência em disco: o estado vive em memória, replicado entre as engines.
- Eventos de jogo (`match.started` e `match.finished`) e o simulador de partidas (ADR-0009).
- As operações `Leave` e `Vote`, que respondem `UNIMPLEMENTED`.
- CI e observabilidade (ADR-0007).

Nenhuma dessas partes exige mudar a arquitetura. O contrato gRPC já prevê `Leave`, `Vote` e os estados `IN_MATCH` e `PENALIZED`.
