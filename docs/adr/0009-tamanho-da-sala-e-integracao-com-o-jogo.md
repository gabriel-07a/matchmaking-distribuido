# ADR-0009: Sala de 5 jogadores e integração com o jogo por eventos

- **Status:** Aprovado, implementado parcialmente (ver ADR-0010)
- **Data:** 2026-11-19
- **Dono:** Ambos

## Contexto

O jogo ao qual o matchmaking vai se conectar terá **no máximo 5 jogadores por partida** (todos contra todos ou cooperativo), sem times. O jogo será desenvolvido à parte, com apoio de IA, e **não pode atrasar o trabalho de sistemas distribuídos**, que é o que o edital avalia.

Além disso, o sistema precisa de um jeito de saber **quando uma partida termina**, para tirar os jogadores de `EM_PARTIDA`. Sem isso, eles ficariam presos e a regra "ninguém em duas salas" os bloquearia para sempre.

## Decisão

### 1. Tamanho da sala parametrizável

`PLAYERS_PER_MATCH = 5`, no ConfigMap do Kubernetes. Não há divisão em times.

**Formação da sala:** como a fila já está ordenada por MMR, o pareamento é uma **janela deslizante de 5 tickets consecutivos**. A partir da âncora (ticket mais antigo), escolhe-se a janela de 5 que a contém e tem a **menor diferença entre o maior e o menor MMR**, dentro da janela permitida.

**Janela permitida:** começa em ±50 e cresce +25 a cada 5 s de espera, até ±400. Quem acabou de entrar é pareado com gente muito parecida; quem espera aceita diferenças maiores. (Esse é o equilíbrio central do matchmaking: qualidade da partida contra tempo de espera.)

**Fora do escopo:** região (uma região só).

### 2. Integração com o jogo por eventos no RabbitMQ

```
engine ──match.started──▶ RabbitMQ ──▶ servidor do jogo (ou simulador)
engine ◀──match.finished── RabbitMQ ◀── servidor do jogo
```

- `match.started { matchId, jogadores, enderecoDoServidor, tokenDeEntrada }`
- `match.finished { matchId, classificacao: [playerId, ...] }`. Para um jogo cooperativo, todos na mesma posição.
- Ambos os lados são **idempotentes pelo `matchId`** (entrega pelo menos uma vez).
- O `match.finished` tira os jogadores de `EM_PARTIDA`. Se ele nunca chegar, um **tempo máximo de partida** (valor a definir, por exemplo 10 min) libera os jogadores.
- O engine pode, opcionalmente, **atualizar o MMR** a partir da classificação (Elo por colocação). Só depois que o resto estiver estável.

### 3. Simulador primeiro

O módulo `game-simulator` consome `match.started`, espera cerca de 30 s e publica `match.finished` com uma classificação aleatória. Ele serve para a demonstração e para o teste de carga. O jogo real entra depois **sem alterar uma linha do matchmaking**, porque o contrato é o mesmo.

## Alternativas consideradas

- **Salas 5v5 (10 jogadores).** Era o desenho inicial; abandonado porque o jogo tem no máximo 5.
- **Chamada gRPC síncrona do engine ao servidor do jogo.** Descartado: acopla os dois (se o jogo estiver fora, a criação da partida falha) e perde o desacoplamento no tempo.
- **Jogo dentro do engine.** Descartado: mistura responsabilidades e deixa o sistema distribuído dependente do jogo.

## Consequências

- **Positivas:** o jogo fica desacoplado e é opcional para a nota; o RabbitMQ ganha um segundo uso real, o que reforça a justificativa do middleware; o estado `EM_PARTIDA` tem saída definida; a formação de sala fica mais simples e fácil de testar.
- **Negativas:** mais um tipo de mensagem e um módulo a manter; a atualização de MMR por colocação precisa de uma regra própria (a decidir).
- **Atualizar quando esta decisão for aprovada:** os diagramas (que mostram "5v5" e "x10") e o `contratos.md`.

## Como validar

- Teste de carga com milhares de jogadores: salas de exatamente 5, diferença máxima de MMR dentro do limite da janela.
- Matar o simulador durante partidas: as mensagens ficam no RabbitMQ e são processadas quando ele volta.
- Enviar `match.finished` duplicado e conferir que não há efeito repetido.

## Situação na entrega (2026-12-07)

- **Sala de 5 e janela deslizante:** implementadas como descrito (janela de ±50, +25 a cada 5 s, até ±400). O tamanho da sala está em `MatchmakingConfig`, não num ConfigMap.
- **Integração com o jogo por RabbitMQ e simulador:** adiados. A entrega termina na formação da sala e no envio do `READY_CHECK` ao jogador.

## Referências

- Elo (1978), *The Rating of Chessplayers, Past and Present* (base do rating usado como MMR).
- Coulouris et al., cap. 6 (comunicação indireta).
