# ADR-0008: PostgreSQL fora do caminho crítico

- **Status:** Adiado (ver ADR-0010)
- **Data:** 2026-11-19
- **Dono:** Pessoa 2

## Contexto

A fila e as salas vivem na memória do engine (ADR-0004), porque o pareamento precisa responder em microssegundos a milissegundos. Mas algumas informações **não podem ser esquecidas**: o histórico de partidas, as penalidades de quem não aceitou o Ready Check e as estatísticas.

## Decisão

Usar o **PostgreSQL** apenas para dados duráveis, **fora do caminho do pareamento**.

- **O que grava:** partidas confirmadas (`MATCH_COMMITTED`), penalidades e estatísticas consolidadas.
- **Gravação assíncrona:** depois do commit da partida, uma virtual thread separada grava. Se o banco estiver lento ou fora do ar, o pareamento continua e a gravação é repetida com espera crescente.
- **Idempotência:** `matchId` é a chave primária e a inserção usa `ON CONFLICT DO NOTHING`. Se, depois de um failover, o novo primário gravar de novo a mesma partida, o banco recusa o duplicado, o que reforça o invariante de "nenhuma partida duplicada".
- **Leitura:** a única consulta no caminho de entrada é a de **penalidade ativa** no `Enqueue`, e fica em cache na memória do engine. Nunca é feita dentro do laço de pareamento.
- **Esquema:** migrações com Flyway (`V1__init.sql`: partidas, penalidades, estatísticas).
- **Implantação:** `StatefulSet` com volume persistente.

## Alternativas consideradas

- **Gravar no caminho principal.** Descartado: acrescenta latência de disco a cada operação e acopla o pareamento à disponibilidade do banco.
- **Guardar a fila no banco.** Descartado pelo mesmo motivo; e tiraria o algoritmo de replicação do código do grupo.
- **Redis.** Outro componente sem ganho claro; o histórico precisa de consultas relacionais.
- **Sem banco.** Descartado: as penalidades se perderiam ao reiniciar, e não haveria histórico para o relatório.

## Consequências

- **Positivas:** o pareamento não depende do banco; histórico e punições duráveis; idempotência simples.
- **Negativas:** consistência eventual entre a memória e o banco (uma partida recém-criada pode demorar a aparecer no histórico); se o engine cair antes de gravar, o backup promovido refaz a gravação a partir do log (por isso a idempotência é obrigatória).

## Como validar

- Derrubar o PostgreSQL durante a carga: o pareamento continua; ao voltar, as partidas pendentes são gravadas sem duplicar.
- Repetir a gravação da mesma partida e conferir uma só linha.

## Situação na entrega (2026-12-07)

Não implementado nesta entrega. Não há histórico de partidas nem penalidades. O estado da fila vive em memória e sobrevive à queda de uma engine pela replicação primário-backup (ADR-0004).

## Referências

- Documentação do PostgreSQL (`INSERT ... ON CONFLICT`) e do Flyway.
