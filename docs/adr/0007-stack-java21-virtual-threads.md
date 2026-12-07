# ADR-0007: Stack: Java 21, virtual threads, sem Spring, Maven multi-módulo

- **Status:** Aprovado, implementado parcialmente (ver ADR-0010)
- **Data:** 2026-11-19
- **Dono:** Ambos

## Contexto

O grupo tem dois estudantes e um mês. A arguição é individual, então cada um precisa saber **explicar o que o código faz e por quê**, inclusive o da outra pessoa. O sistema tem muitas conexões ociosas (WebSocket, gRPC, AMQP) e estado crítico que precisa ser manipulado sem condições de corrida.

## Decisão

**Linguagem:** Java 21, usando threads de forma deliberada:

| Onde | Tipo de thread | Motivo |
|---|---|---|
| WebSocket, gRPC, AMQP, JDBC | **Virtual threads** (`Executors.newVirtualThreadPerTaskExecutor()`) | Milhares de conexões que passam a maior parte do tempo esperando; uma virtual thread por conexão custa quase nada |
| Laço de pareamento de cada faixa | **1 thread de plataforma por faixa** (*single writer*) | Só uma thread altera a fila daquela faixa; as demais enviam comandos por uma `BlockingQueue` |
| Heartbeat e detector de falhas | `ScheduledExecutorService` | Exigem horário certo (500 ms) |

O *single writer* faz a ordem de processamento coincidir com a ordem do log de replicação (o número de sequência vem de graça) e elimina quase todo lock.

**Cuidados com virtual threads no Java 21:** não usar `synchronized` ao redor de I/O (a virtual thread fica presa à thread real, o *pinning*), usando `ReentrantLock`; nunca criar pool de virtual threads (uma por tarefa); passar o executor ao servidor gRPC.

**Bibliotecas, sem Spring:** Javalin (WebSocket/HTTP), grpc-java + protobuf, `amqp-client` (RabbitMQ), JDBC + HikariCP + Flyway (PostgreSQL), Micrometer + Prometheus (métricas), JUnit 5 + Testcontainers (testes).

**Build e repositório:** Maven multi-módulo em monorepo.

```
contracts/          .proto (contrato entre router e engine)
common/             modelo e configuração compartilhados
match-router/       Pessoa 1
matchmaker-engine/  Pessoa 2
game-simulator/     simula o jogo (ADR-0009)
```

**Fluxo de trabalho:** uma branch por pessoa (`feature/router`, `feature/engine`), pull request com revisão do outro, CI com GitHub Actions (`mvn -B verify`) obrigatório na `main`. Mudanças em `contracts/` são combinadas antes.

## Alternativas consideradas

- **Spring Boot.** Muito acontece "por mágica" (injeção, threads, configuração). Dificulta explicar cada thread na arguição.
- **Go.** Boa opção para concorrência, mas o grupo escolheu Java 21 e as estruturas (`ConcurrentSkipListMap`) já estão na biblioteca padrão.
- **Corrotinas Kotlin ou atores (Akka).** Mais conceitos novos para o prazo.

## Consequências

- **Positivas:** poucas dependências, comportamento explícito, modelo de concorrência simples de defender (estado alterado por uma única thread).
- **Negativas:** mais código "manual" (conexões, configuração) do que com um framework; o grupo precisa cuidar do *pinning*.
- **Observação:** o `.proto` vira o primeiro marco do projeto, porque libera o trabalho em paralelo.

## Como validar

- `mvn -B verify` verde no CI a cada pull request.
- Testes de unidade do balanceador (cargas simuladas) e da replicação/promoção do backup.

## Situação na entrega (2026-12-07)

- Java 21, sem Spring, Maven multi-módulo (`contracts`, `common`, `match-router`, `matchmaker-engine`): como planejado.
- **Single writer:** cada grupo de replicação da engine tem uma thread exclusiva (`ScheduledExecutorService`) que faz as alterações da fila, a varredura, o heartbeat e a replicação. As threads do gRPC entregam o trabalho com `submit()` e esperam, sem locks.
- **Virtual threads:** não foram adotadas; o gRPC e o Javalin usam os executores padrão.
- **Bibliotecas:** só Javalin, grpc-java, protobuf e JUnit 5. AMQP, JDBC, Micrometer e Testcontainers não foram necessários, porque as partes que os usariam foram adiadas.
- O módulo `game-simulator` e o CI no GitHub Actions não foram criados.

## Referências

- JEP 444 (Virtual Threads), documentação do Java 21.
