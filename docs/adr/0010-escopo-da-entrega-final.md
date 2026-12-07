# ADR-0010: Escopo da entrega final

- **Status:** Aprovado
- **Data:** 2026-12-07
- **Dono:** Ambos
- **Altera:** ADR-0001, 0002, 0003, 0004, 0005, 0006, 0007, 0008, 0009 (ver a seção "Situação na entrega" de cada um)

## Contexto

Os ADRs 0001 a 0009 descrevem o sistema completo planejado em 2026-11-19. Na reta final, com o prazo de entrega, o grupo precisou escolher o que implementar primeiro.

O critério foi o edital. Os quatro requisitos obrigatórios (middleware justificado, VIM, tolerância a falhas e balanceamento de carga, os dois últimos implementados pelo grupo) vêm antes de qualquer funcionalidade de produto. Tudo o que não sustenta um desses requisitos foi adiado ou simplificado.

## Decisão

### Implementado

| Parte | Onde | ADR |
|---|---|---|
| WebSocket entre jogador e router | `match-router` | 0001 |
| gRPC entre router e engine (`Enqueue`, `GetLoad`, stream `SubscribeEvents`) | `contracts/matchmaking.proto` | 0001 |
| gRPC entre engines (`Replicate`, `Heartbeat`) | `contracts/peer.proto` | 0001, 0004 |
| Implantação no k3s (3 engines, router com 2 réplicas, Services, readiness probes) | `deploy/k8s/` | 0002 |
| Balanceamento por carga medida, com transbordo por faixa | `match-router` | 0003 |
| Replicação primário-backup síncrona em anel, heartbeat, promoção por época e rebaixamento do primário zumbi | `matchmaker-engine` | 0004 |
| Fila ordenada por MMR e pareamento por janela deslizante de 5 | `matchmaker-engine` | 0009 |
| Java 21, sem Spring, Maven multi-módulo, *single writer* por grupo | todos os módulos | 0007 |

### Simplificado

| Planejado | Entregue | Motivo |
|---|---|---|
| Nota de carga combinando fila, p95 da varredura e CPU (0003) | Carga = tickets esperando na fila | É a medida que mais reflete o trabalho pendente e não precisa de métricas extras |
| Dividir o intervalo de MMR na mediana (0003) | Transbordo da faixa inteira: novos jogadores da faixa cheia vão para a engine mais leve, em fila separada | Mais simples de explicar e testar; mantém as faixas sem misturar |
| Sem carga mínima (0003) | Só desvia com pelo menos 10 jogadores na fila | Com poucos jogadores o desvio espalhava a faixa e impedia de juntar 5 numa sala |
| Log com número de sequência (0004) | Uma operação por vez na thread do grupo, replicada antes do ack, mais snapshot para ressincronizar | O *single writer* já garante a ordem; o snapshot cobre a backup que reinicia |
| Engine que volta entra como backup (0004) | Engine que volta se rebaixa e fica sem papel (sem failback) | Exigiria transferência de estado no sentido inverso |
| StatefulSet e headless Service para as engines (0002) | Um Deployment e um Service por engine | A engine não usa disco; a identidade vem do `ENGINE_ID`. Um Service por engine também evita que o kube-proxy balanceie, porque cada um aponta para um único pod |
| Virtual threads para as conexões (0007) | Executores padrão do gRPC e do Javalin | Não fez diferença na escala dos testes |

### Adiado

| Parte | ADR | Consequência |
|---|---|---|
| RabbitMQ | 0001, 0005, 0009 | O middleware da entrega é o gRPC (mais o WebSocket com o jogador). O requisito 1 continua atendido |
| Ready Check com votação, timer com TTL e DLX, penalidade | 0005 | O router envia o `READY_CHECK` ao jogador quando recebe o `MatchFound`, sem aceite nem recusa |
| Empréstimo de tickets entre engines (`BorrowCandidates`, `ConfirmBorrow`) | 0006 | Jogadores da mesma faixa em engines diferentes (transbordo) não são pareados entre si |
| PostgreSQL (histórico e penalidades) | 0008 | Não há persistência; o estado vive em memória, replicado entre as engines |
| Eventos com o jogo (`match.started`, `match.finished`) e simulador | 0009 | A entrega termina na formação da sala |
| `Leave` e `Vote` | 0001 | Respondem `UNIMPLEMENTED` |
| HPA, PodDisruptionBudget, anti-affinity, Prometheus/Grafana, CI | 0002, 0007 | Os recursos do VIM usados são Deployments, Services e readiness probes |

## Consequências

- **Os quatro requisitos do edital estão atendidos**, com os algoritmos de tolerância a falhas e de balanceamento implementados pelo grupo e testados (ver `docs/relatorio/`).
- Os ADRs originais continuam válidos como projeto completo. O que foi adiado pode ser retomado sem mudar a arquitetura: o contrato gRPC já prevê `Leave`, `Vote` e `IN_MATCH`/`PENALIZED`.
- A proposta (`docs/one-pager.md`) descreve o sistema completo. Esta ADR registra a diferença entre ela e o que foi entregue.
