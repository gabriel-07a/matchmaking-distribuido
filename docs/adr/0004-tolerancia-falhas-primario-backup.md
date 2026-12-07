# ADR-0004: Tolerância a falhas: replicação primário-backup com época

- **Status:** Aprovado, implementado (ver ADR-0010 para as diferenças)
- **Data:** 2026-11-19
- **Dono:** Pessoa 2
- **Requisito do edital:** 3 (algoritmo de tolerância a falhas implementado pelo grupo)

## Contexto

A fila de cada faixa vive **na memória** do engine (`ConcurrentSkipListMap`), por desempenho. Se o engine cair, a memória se perde, e com ela os jogadores em espera e as salas em andamento. O Kubernetes recria o pod, mas isso leva alguns segundos e não recupera a RAM. O edital exige que o algoritmo seja do grupo, e o VIM só pode complementá-lo.

## Decisão

**Replicação passiva (primário-backup), síncrona, com heartbeat e época.**

**Topologia em anel** (3 engines): o engine `i` é primário da faixa `i` e backup da faixa `i-1`.

| Engine | Primário de | Backup de |
|---|---|---|
| engine-0 | PRATA | DIAMANTE |
| engine-1 | OURO | PRATA |
| engine-2 | DIAMANTE | OURO |

**Replicação.** Toda mudança de estado (entrar, sair, reservar sala, votar, commit) recebe um número de sequência e é enviada ao backup por gRPC (`Replicate`). O primário **só confirma ao jogador depois do ack do backup**. Se o backup estiver fora, o primário segue em modo degradado e expõe isso em métrica.

**Detecção.** O backup recebe `Heartbeat` a cada **500 ms**. Sem nenhum por **2 s** (4 perdidos), considera o primário suspeito.

**Promoção.** O backup se promove e incrementa a **época** (`7 → 8`). Todas as mensagens de replicação e de empréstimo levam a época, e quem recebe uma **época menor é rejeitado**.

**Primário zumbi (split-brain).** A resposta do heartbeat carrega a época de quem responde. Um primário antigo que volta e recebe uma época maior sabe que perdeu a autoridade e se rebaixa a backup.

**Descoberta.** O router lê papel e época no `GetLoad` e, se chamar um engine que não é mais primário, recebe `NOT_PRIMARY` e atualiza o mapa.

**Volta do pod.** O Kubernetes recria o engine com o mesmo nome (StatefulSet). Ele entra como backup, recebe um snapshot da fila e passa a receber o log.

**Idempotência.** `Enqueue`, `Leave` e `Vote` podem ser repetidos sem efeito colateral. Por isso o router reenvia depois de um failover sem risco.

## Alternativas consideradas

- **Fila em Redis (estado externo).** Mais simples, mas tira o algoritmo do nosso código e cria outro ponto único de falha.
- **Raft próprio entre os engines.** Mais rigoroso, mas arriscado para o prazo de um mês.
- **Replicação assíncrona.** Perde jogadores recém-confirmados numa queda; viola o invariante.
- **Confiar só no reinício do pod pelo Kubernetes.** O edital proíbe que o VIM substitua o algoritmo.

## Consequências

- **Positivas:** a fila sobrevive à queda do primário; o failover leva cerca de 2 s; a aplicação direta de conceitos de replicação passiva e detecção de falhas.
- **Negativas e limites (registrar no relatório):**
  - Replicação síncrona acrescenta latência ao caminho principal.
  - O timeout de 2 s é uma troca: curto demais gera falsos positivos (pausa do coletor de lixo, soluço de rede); longo demais atrasa o failover.
  - Se **primário e backup caírem juntos**, a faixa se perde. Mitigação: `podAntiAffinity` e `PodDisruptionBudget` (ADR-0002).
  - Não há consenso formal. Durante uma partição de rede prolongada pode existir um breve período com dois primários, até o heartbeat ou a época os reconciliar. A época impede que escritas antigas sejam aceitas.

## Como validar

- Com carga rodando e salas em Ready Check, matar o primário (Chaos Mesh ou `kubectl delete pod`).
- Verificador de invariantes (`tools/invariant-checker`): **0 jogadores perdidos, 0 em duas salas, 0 partidas duplicadas**.
- Medir o tempo de failover e acompanhar no Grafana o papel e a época de cada engine.
- Cenário extra: matar o backup; e cenário de primário zumbi com atraso de rede injetado.

## Situação na entrega (2026-12-07)

Implementado: anel, replicação síncrona antes do ack, heartbeat de 500 ms, timeout de 2 s, promoção com época + 1, recusa de época menor e rebaixamento do primário zumbi. Detalhes e resultados em `docs/relatorio/engine-e-tolerancia-a-falhas.md`.

Diferenças:
- **Replicação:** sem número de sequência. A ordem é garantida porque todas as alterações do grupo rodam numa única thread e cada uma é replicada antes da próxima. Uma backup que reinicia recebe um snapshot do grupo inteiro.
- **Estados replicados:** entrada na fila e saída dos tickets que formaram sala. Leave, votos e commit não existem nesta entrega.
- **Volta do pod:** a engine que volta descobre a época maior e se rebaixa, mas não vira backup do grupo (sem failback). Se ela voltar em menos de 2 s, antes da promoção, a fila daquele grupo se perde; por isso a demonstração usa `kubectl scale` em vez de `kubectl delete pod`.
- **Uma falha por vez:** o grupo assumido fica sem backup.

## Referências

- Coulouris et al., cap. 18 (replicação, modelo passivo).
- Tanenbaum e van Steen, cap. 8 (tolerância a falhas, detecção de falhas, recuperação).
