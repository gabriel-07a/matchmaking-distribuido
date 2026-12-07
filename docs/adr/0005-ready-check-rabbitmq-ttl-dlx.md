# ADR-0005: Ready Check com TTL e dead letter exchange em quorum queues

- **Status:** Adiado (ver ADR-0010)
- **Data:** 2026-11-19
- **Dono:** Pessoa 2
- **Requisito do edital:** 1 (middleware, com escolha justificada)

## Contexto

Depois de formar uma sala, o engine abre um **Ready Check** de 15 s: todos precisam aceitar. Se alguém recusar ou o tempo acabar, a sala é desfeita, quem não aceitou é punido e os outros voltam ao topo da fila.

O prazo de 15 s precisa **sobreviver à queda do engine**. Se o timer estivesse só na memória dele, uma queda aos 7 s deixaria os jogadores presos em `RESERVADO`.

## Decisão

Usar o RabbitMQ como **timer durável**:

```
engine ──publica──▶ ready-check-exchange ──▶ ready-check-queue ──(15 s)──▶ ready-check-dlx ──▶ ready-check-expired ──▶ engine
        (confirm)                             quorum, TTL de fila,                                (consome, trata,
                                              SEM consumidor                                       ack manual)
```

1. O engine publica `{roomId, faixa, jogadores, prazo, época}` com **publisher confirm**. A sala só é considerada aberta depois do "ok" do broker.
2. A `ready-check-queue` é uma **quorum queue** (replicada por Raft entre os nós do RabbitMQ), com **TTL no nível da fila** (`x-message-ttl`, 15 s) e `x-dead-letter-exchange`. **Não tem consumidor**: se alguém lesse a mensagem, ela sairia da fila e nunca expiraria.
3. Ao expirar, o broker move a mensagem para a DLX e dali para `ready-check-expired`, consumida pelo **primário atual da faixa**, com **ack manual** depois de tratar a sala.
4. **Idempotência:** se a sala já foi resolvida (todos aceitaram ou alguém recusou antes), a mensagem que chega é **ignorada**.
5. Os votos chegam pelo `Vote` (gRPC), são replicados ao backup (ADR-0004) e resolvem a sala assim que 5 aceitam ou alguém recusa.
6. **Regras de negócio:**
   - `Leave` durante o Ready Check conta como recusa.
   - Quem aceitou volta à fila **preservando a hora de entrada original**, então fica à frente por antiguidade, sem furar fila.

**Quando o engine cai (cenário-chave):**

| Momento da queda | Resultado |
|---|---|
| Antes de publicar | A sala nunca existiu; os jogadores continuam na fila (replicada) |
| Depois de publicar, antes de replicar a reserva | A mensagem chega à DLX, mas o novo primário não conhece a sala e a **ignora**; os jogadores seguem na fila |
| Depois de publicar e replicar | O backup promovido conhece a sala; a mensagem chega aos 15 s e ele a resolve normalmente |
| Depois do ack da DLX | A sala já está resolvida; uma repetição é ignorada |

## Alternativas consideradas

- **Timer em memória do engine** (`ScheduledExecutor`). Perde-se com o engine.
- **Recalcular os timers no backup ao se promover**, a partir do prazo guardado no log replicado. É viável sem o RabbitMQ. Mantemos o prazo no log também como **defesa em profundidade**, mas o RabbitMQ fornece o timer independente da correção da nossa replicação.
- **TTL por mensagem.** A expiração só é verificada quando a mensagem chega ao início da fila. Como todas as salas têm 15 s, o TTL de fila garante a ordem.
- **Consumir a `ready-check-queue` e esperar.** A mensagem sairia da fila e nunca iria para a DLX.
- **gRPC entre engines para o prazo.** Não sobrevive à queda de quem o envia.

## Consequências

- **Positivas:** timer independente do processo do engine; semântica nativa de expiração; demonstra comunicação indireta e desacoplamento no tempo; usa os recursos que o edital cita (confirmações, DLX, quorum queues).
- **Negativas:** mais um componente a operar; entrega *pelo menos uma vez* exige idempotência; o RabbitMQ replicando suas filas **não substitui** a replicação do engine (protege a mensagem, não a fila de jogadores nem as salas).
- **A confirmar na documentação da versão usada:** a estratégia de dead-letter *at-least-once* para quorum queues, o limite de entregas (*delivery limit*) e a sintaxe exata dos argumentos da fila.

## Como validar

- Matar o engine aos 7 s com votos parciais; ver o backup resolver a sala aos 15 s (punir ausentes, devolver os aceitantes).
- Teste de idempotência: enviar a mesma mensagem expirada duas vezes e confirmar que não há efeito duplicado.

## Situação na entrega (2026-12-07)

Não implementado nesta entrega. Quando uma sala é formada, a engine publica o `MatchFound` e o router envia `READY_CHECK` aos jogadores, mas não há aceite, recusa, timer nem penalidade. Sem esse fluxo, o RabbitMQ deixou de ser necessário e não foi implantado.

## Referências

- Coulouris et al., cap. 6 (comunicação indireta).
- Documentação do RabbitMQ: quorum queues, dead letter exchanges, publisher confirms, consumer acknowledgements.
