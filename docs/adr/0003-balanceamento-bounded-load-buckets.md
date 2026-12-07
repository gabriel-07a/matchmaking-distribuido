# ADR-0003: Balanceamento de carga: Bounded-Load Buckets

- **Status:** Aprovado, implementado com simplificações (ver ADR-0010)
- **Data:** 2026-11-19
- **Dono:** Pessoa 1
- **Requisito do edital:** 4 (algoritmo de balanceamento implementado pelo grupo)

## Contexto

A fila de jogadores é dividida por **faixa de MMR** (PRATA 0–999, OURO 1000–1999, DIAMANTE 2000+), e cada faixa é atendida por um engine. A carga é desigual por natureza: uma faixa pode lotar enquanto outra fica ociosa.

Duas coisas precisam ficar separadas:
- **Fila lógica:** uma fatia de MMR.
- **Engine:** o processo que executa uma ou mais filas lógicas, cada uma em sua própria thread.

O `Service` do Kubernetes faz round-robin, mas não sabe o que é faixa de MMR. Além disso, **o edital proíbe que o balanceamento seja só recurso do VIM**.

## Decisão

O router mantém um **mapa** "intervalo de MMR → engine" e o ajusta conforme a carga.

1. **Medir.** Cada engine devolve no `GetLoad`, a cada 500 ms, uma nota de carga combinando tamanho da fila, tempo (p95) da última varredura e CPU.
2. **Limite.** Se um engine passa de **1,25× a média**, é considerado cheio (*bounded load*).
3. **Dividir.** O intervalo do engine cheio é dividido no ponto que separa aproximadamente metade dos tickets.
4. **Destino.** O engine de menor carga. Pequeno bônus para o vizinho em MMR: se a carga dele for no máximo 20% maior, prefere o vizinho (menos tráfego de empréstimo, ADR-0006).
5. **Só para novos jogadores.** A mudança vale para quem entra depois, sem migrar a fila existente. Os tickets antigos saem da fila por pareamento ou expiração.
6. **Juntar de volta.** Abaixo de **0,8× a média**. A folga entre 1,25 e 0,8, mais uma espera mínima de **10 s** entre mudanças, evita oscilação.
7. **Réplicas do router.** Cada uma calcula o mapa a partir da mesma tabela de carga. Pequenas diferenças momentâneas **não comprometem a correção**: o mapa só afeta o desempenho, e o empréstimo de tickets (ADR-0006) permite parear jogadores do mesmo intervalo mesmo em engines diferentes.

O engine do Diamante pode, por exemplo, executar também uma fila lógica "Prata 700–999", sem misturar esses jogadores com a fila Diamante.

## Alternativas consideradas

- **`Service` do Kubernetes (round-robin).** Descartado: é recurso do VIM, o que o edital não aceita como algoritmo do grupo, e não conhece faixas.
- **Menor carga / power of two choices, sem faixas.** Descartado: dispersaria jogadores de MMR parecido entre engines e quebraria o pareamento.
- **Hash consistente por `playerId`.** Descartado pelo mesmo motivo: separa quem deveria ser pareado.
- **Migração ao vivo da fila para outro engine.** Descartado: handoff arriscado (dupla posse), custo alto para o prazo.

## Consequências

- **Positivas:** o algoritmo é nosso e demonstrável; usa informação de domínio (MMR) que o VIM não tem; a mesma ferramenta resolve a borda criada por uma divisão (ADR-0006).
- **Negativas:** surgem novas bordas a cada divisão; os parâmetros (1,25, 0,8, 10 s, peso do vizinho) precisam de calibração; duas réplicas do router podem divergir por instantes.
- **Interação com tolerância a falhas:** depois de um failover, o engine que assumiu fica com duas faixas e provavelmente passa do limite. O balanceador então redistribui. **A tolerância a falhas devolve a correção; o balanceamento devolve o desempenho.**

## Como validar

- Teste de carga (k6) com 70% dos jogadores na faixa PRATA.
- Comparar **mapa fixo** versus **algoritmo ligado**: carga por engine e tempo na fila (p95) no Grafana.
- Critério de aceite: nenhum engine acima de 1,25× a média por mais de alguns ciclos, e queda do p95 em relação ao mapa fixo.

## Situação na entrega (2026-12-07)

- **Medir:** o `GetLoad` devolve como carga o número de tickets esperando nos grupos em que a engine é primária. Não entram p95 nem CPU.
- **Limite:** 1,25× a média, como planejado, e só com pelo menos **10 jogadores** na fila da primária.
- **Dividir:** em vez de dividir o intervalo de MMR na mediana, os novos jogadores da faixa cheia vão para a engine de menor carga (transbordo da faixa). Lá eles entram numa fila separada da partição, então as faixas não se misturam.
- **Só para novos jogadores:** mantido.
- **Juntar de volta:** acontece sozinho quando a primária deixa de passar do limite. Não há espera mínima de 10 s.
- **Engine fora do ar:** uma engine que não responde ao `GetLoad` por 2 s sai do balanceamento, e o router tenta a próxima quando recebe `UNAVAILABLE` ou `NOT_PRIMARY`.
- O bônus para o vizinho em MMR não foi implementado, porque dependia do empréstimo (ADR-0006, adiado).

## Referências

- Mirrokni, Thorup e Zadimoghaddam, *Consistent Hashing with Bounded Loads*, SODA 2018.
