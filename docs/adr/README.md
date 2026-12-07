# Decisões de arquitetura (ADRs)

Cada arquivo desta pasta registra **uma decisão de projeto**: o contexto, o que foi decidido, o que foi descartado e o que isso custa. Eles alimentam o relatório técnico e a arguição.

**Status:** os ADRs 0001 a 0009 foram aprovados em 2026-11-19 e descrevem o sistema completo planejado. O **ADR-0010** registra o escopo da entrega final: o que foi implementado, simplificado ou adiado. Cada ADR afetado tem uma seção "Situação na entrega".

## Índice

| ADR | Decisão | Dono | Situação na entrega |
|---|---|---|---|
| [0001](0001-middleware-websocket-grpc-rabbitmq.md) | Middleware: WebSocket na borda, gRPC entre serviços, RabbitMQ para o que precisa sobreviver a falhas | Ambos | Parcial: WebSocket e gRPC; RabbitMQ adiado |
| [0002](0002-vim-k3s.md) | VIM: k3s e a fronteira entre recursos do Kubernetes e algoritmos do grupo | Pessoa 1 | Implementado com simplificações |
| [0003](0003-balanceamento-bounded-load-buckets.md) | Balanceamento de carga: Bounded-Load Buckets | Pessoa 1 | Implementado com simplificações |
| [0004](0004-tolerancia-falhas-primario-backup.md) | Tolerância a falhas: replicação primário-backup com época | Pessoa 2 | Implementado |
| [0005](0005-ready-check-rabbitmq-ttl-dlx.md) | Ready Check com TTL e dead letter exchange em quorum queues | Pessoa 2 | Adiado |
| [0006](0006-pareamento-entre-faixas-emprestimo.md) | Pareamento entre faixas: empréstimo de tickets com lease | Pessoa 2 (+ Pessoa 1 no router) | Adiado |
| [0007](0007-stack-java21-virtual-threads.md) | Stack: Java 21, virtual threads, sem Spring, Maven multi-módulo | Ambos | Parcial |
| [0008](0008-persistencia-postgresql-assincrona.md) | PostgreSQL fora do caminho crítico | Pessoa 2 | Adiado |
| [0009](0009-tamanho-da-sala-e-integracao-com-o-jogo.md) | Sala de 5 jogadores e integração com o jogo por eventos | Ambos | Parcial: sala e pareamento; eventos do jogo adiados |
| [0010](0010-escopo-da-entrega-final.md) | Escopo da entrega final: implementado, simplificado e adiado | Ambos | Vigente |

## Requisitos do edital e onde cada um é atendido

| Requisito | ADR |
|---|---|
| 1. Middleware de comunicação, com escolha justificada | 0001 (gRPC e WebSocket) |
| 2. Implantação e gestão por um VIM | 0002 |
| 3. Algoritmo de tolerância a falhas implementado pelo grupo | 0004 |
| 4. Algoritmo de balanceamento de carga implementado pelo grupo | 0003 |
| Recursos do VIM só complementam os algoritmos | 0002 (tabela de fronteira) |

## Como escrever um ADR novo

Copie o modelo abaixo, numere em sequência e abra um pull request. O outro membro do grupo revisa e aprova. Depois de aprovado, uma decisão só muda por um novo ADR que a substitui (marque o antigo como *Substituído por ADR-XXXX*).

```markdown
# ADR-XXXX: Título

- **Status:** Proposto | Aceito | Substituído por ADR-XXXX
- **Data:** AAAA-MM-DD
- **Dono:** Pessoa 1 | Pessoa 2 | Ambos

## Contexto
## Decisão
## Alternativas consideradas
## Consequências
## Como validar
## Referências
```
