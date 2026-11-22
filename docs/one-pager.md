# Matchmaking Distribuído · One-Pager

**Disciplina:** Sistemas Distribuídos · Atividade Final
**Grupo:** André Barbosa e Gabriel Arcanjo · **Data:** 2026-11-19 · **Status:** Aprovado

## Problema

Em jogos online, milhares de jogadores entram na fila ao mesmo tempo e precisam ser agrupados em partidas de **5**, com nível de habilidade parecido, no menor tempo de espera possível. Um servidor único vira gargalo e **ponto único de falha**: se cai, todos perdem a vaga. O desafio é manter filas e salas **corretas** (ninguém em duas salas, ninguém perdido) mesmo com sobrecarga em uma faixa de nível e com queda de máquinas.

## Solução em uma frase

Filas por faixa de MMR(rank do jogador) processadas em memória por engines replicados (primário e backup), com um router que balanceia a carga por faixa, um Ready Check cujo timer sobrevive a falhas no RabbitMQ, e tudo implantado no k3s.

## Arquitetura

```
Jogadores ══WebSocket══▶ Nginx ▶ match-router ×2 ══gRPC══▶ matchmaker-engine ×3 ──▶ PostgreSQL
(navegador, k6)                  (balanceador)             (cada faixa: primário + backup)
                                                                   │
                                                    RabbitMQ (Ready Check, eventos do jogo)
                                                                   │
                                                        servidor do jogo / simulador
Observabilidade: Prometheus + Grafana          VIM: k3s (Deployment e StatefulSets)
```

| Peça | Papel |
|---|---|
| **Router** | Conexões WebSocket, tradução para gRPC, **algoritmo de balanceamento**. Sem estado crítico |
| **Engine** | Fila em memória por faixa (PRATA, OURO, DIAMANTE ou qualquer outro tipo de divisão), pareamento, Ready Check, **replicação e failover**. Estado crítico |
| **RabbitMQ** | Timer durável do Ready Check (TTL + DLX, quorum queues) e eventos com o jogo |
| **PostgreSQL** | Histórico de partidas e penalidades, fora do caminho do pareamento |

## Como atende ao edital

| Requisito | Como |
|---|---|
| Middleware com escolha justificada | WebSocket (borda), gRPC (serviços), RabbitMQ (o que precisa sobreviver a falhas). ADR-0001 |
| VIM | k3s: Deployment (router), StatefulSet (engine, RabbitMQ, PostgreSQL). ADR-0002 |
| Tolerância a falhas **do grupo** | Replicação primário-backup síncrona, heartbeat (2 s) e época contra primário zumbi. ADR-0004 |
| Balanceamento **do grupo** | Bounded-Load Buckets: divide faixa acima de 1,25× a média, só para novos jogadores. ADR-0003 |
| VIM só complementa | O Kubernetes recria pods e escala routers; o código garante que a fila não se perca nem sobrecarregue. Tabela de fronteira no ADR-0002 |

## Algoritmos próprios

1. **Bounded-Load Buckets (balanceamento).** O router mede a carga dos engines a cada 500 ms e redistribui faixas de MMR quando um passa de 1,25× a média.
2. **Replicação primário-backup com época (tolerância a falhas).** Cada mudança é replicada antes do ack; sem heartbeat por 2 s o backup assume e incrementa a época.
3. **Empréstimo de tickets com lease (pareamento entre faixas).** Resolve a borda entre faixas sem permitir um jogador em duas salas. ADR-0006.

## Demonstração ao vivo

1. Cluster k3s com 3 nós e o painel do Grafana abertos.
2. k6 sobe milhares de jogadores, com 70% na faixa PRATA. O balanceador divide a faixa e o tempo de espera cai (comparado com mapa fixo).
3. Com salas em Ready Check, o Chaos Mesh mata o engine primário.
4. O backup assume em cerca de 2 s; o painel mostra papel e época mudando.
5. O verificador de invariantes fecha em **0 jogadores perdidos, 0 em duas salas, 0 partidas duplicadas**.
6. Segundo cenário: matar o engine **no meio de um empréstimo** entre faixas e mostrar os tickets voltando sozinhos.

## Stack

Java 21 (virtual threads, sem Spring), Javalin, gRPC, RabbitMQ, PostgreSQL, k3s, Prometheus e Grafana, k6, Chaos Mesh, Maven multi-módulo, GitHub Actions.

## Divisão do trabalho

| Pessoa 1 | Pessoa 2 |
|---|---|
| Nginx, router, **balanceamento**, tela da demo | Engine, **replicação e failover**, Ready Check, empréstimo de tickets |
| Manifests do k8s, Prometheus e Grafana, k6 | PostgreSQL, Chaos Mesh, RabbitMQ |
| **Juntos:** `.proto`, verificador de invariantes, simulador do jogo, relatório e ensaio da arguição | |

## Riscos e limitações

- **Primário e backup caírem juntos** perde a faixa. Mitigação: anti-affinity e PodDisruptionBudget. Limitação conhecida.
- **Plano de controle do k3s com 1 servidor** é um ponto único de falha (os pods continuam rodando).
- **Sem consenso formal** entre engines: durante uma partição de rede longa pode haver breve período com dois primários, contido pela época.
- **Escopo:** o empréstimo entre faixas é o item mais arriscado; plano de reserva é particionar por modo de jogo. O jogo real é opcional: o simulador cumpre o contrato.

## Cronograma (4 semanas)

| Semana | Entrega |
|---|---|
| 1 | Decisões fechadas, `.proto`, CI, esqueleto ponta a ponta no k3s |
| 2 | Balanceamento, pareamento por faixa, Ready Check com RabbitMQ |
| 3 | Replicação primário-backup, Chaos Mesh, verificador de invariantes |
| 4 | Empréstimo entre faixas, testes de carga, relatório, ensaio da demo |
