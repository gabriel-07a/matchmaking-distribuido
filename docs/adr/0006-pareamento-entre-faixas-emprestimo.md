# ADR-0006: Pareamento entre faixas: empréstimo de tickets com lease

- **Status:** Adiado (ver ADR-0010)
- **Data:** 2026-11-19
- **Dono:** Pessoa 2 (protocolo entre engines) e Pessoa 1 (descobrir no router quais engines a janela atinge)
- **Requisito do edital:** 3 e 4 (complementa o balanceamento e a tolerância a falhas)

## Contexto

Cada jogador vive em **um** engine, e a janela de MMR chega a ±400. Um jogador perto da borda entre duas faixas (por exemplo 990 na PRATA e 1010 no OURO) **precisa poder ser pareado** com quem está do outro lado. O mesmo problema aparece quando o balanceador divide uma faixa em dois engines (ADR-0003).

A regra que não pode quebrar: **um jogador nunca fica em duas salas.**

## Decisão

Um engine **empresta tickets** de um vizinho, com reserva por tempo limitado (*lease*), em duas fases.

1. O dono da sala é o engine com o **ticket mais antigo** (a âncora). Ele tenta primeiro formar a sala só com a própria fila.
2. Se faltarem jogadores e a janela da âncora **cruzar uma borda**, ele chama `BorrowCandidates(intervaloMmr, quantidade, requestId, lease=2s)` no engine vizinho. Isso só ocorre depois de a âncora esperar alguns segundos.
3. O vizinho (processando comandos em uma thread única) marca até N tickets daquele intervalo como `EMPRESTADO(requestId, expiraEm)`, tira-os do próprio pareamento, **replica essa mudança ao seu backup** e devolve os candidatos **na hora**, mesmo que sejam menos que o pedido.
4. O dono forma a sala com os locais mais os emprestados e abre o Ready Check.
5. O dono chama `ConfirmBorrow(requestId, usados)`. O vizinho remove definitivamente os usados e devolve à fila os que sobraram.

Estados de um ticket (sempre exatamente um):

```
NA_FILA ──empréstimo──▶ EMPRESTADO ──confirmado──▶ RESERVADO ──▶ EM_PARTIDA
   ▲                        │
   └──── lease expira ──────┘   (o vizinho recupera sozinho)
```

**Falhas:**

| O que acontece | Resultado |
|---|---|
| O dono cai depois de pedir | O lease de 2 s expira no vizinho e os tickets voltam à fila dele. Nada trava |
| O vizinho cai | O pedido falha por prazo; o dono segue só com a fila local |
| Os dois se pedem ao mesmo tempo | Sem deadlock: o empréstimo não espera, devolve o que tiver |
| O primário do vizinho foi trocado | A época é conferida; pedido ou confirmação com época antiga é rejeitado |
| A confirmação chega depois do lease | O vizinho já devolveu os tickets; o dono vê `EXPIRADO` e descarta a sala |

O lease evita o travamento clássico do commit em duas fases: um coordenador morto não prende os participantes.

## Alternativas consideradas

- **Aceitar a borda como limitação** (faixas isoladas). Descartado: o problema foi apontado como inaceitável.
- **Partir por modo de jogo em vez de por MMR.** Elimina a borda, mas enfraquece o balanceamento (só reparte filas inteiras). Fica como **plano de reserva** se o prazo apertar.
- **Duplicar o ticket nas duas filas.** Descartado: viola o invariante de "um jogador, uma sala" sem uma transação distribuída.
- **Commit em duas fases clássico, com bloqueio.** Descartado: um coordenador morto bloquearia os participantes.

## Consequências

- **Positivas:** resolve as duas fontes de borda (faixas fixas e divisões do balanceador) com um só mecanismo; o mapa do router passa a ser só uma dica de desempenho; gera um segundo cenário forte de falha para a demonstração.
- **Negativas:** mais trabalho para a Pessoa 2; novas chamadas no `.proto` (`BorrowCandidates`, `ConfirmBorrow`); um estado a mais no log de replicação; tráfego extra entre engines, que é baixo porque só ocorre para quem espera e cruza a borda.
- **Ordem de implementação:** depois da replicação estar estável (semana 3 ou 4).

## Como validar

- Jogador em 990 e outro em 1010, em engines diferentes, são pareados.
- Matar o dono **no meio** de um empréstimo: os tickets voltam sozinhos e o verificador de invariantes termina em 0 perdidos, 0 duplicados.
- Matar o vizinho durante o empréstimo.

## Situação na entrega (2026-12-07)

Não implementado nesta entrega. O transbordo do balanceamento coloca os novos jogadores de uma faixa cheia numa fila separada em outra engine. Esses jogadores são pareados entre si, mas não com os da engine original, porque o empréstimo de tickets não existe.

## Referências

- Tanenbaum e van Steen, cap. 8 (compromisso distribuído, 2PC e seus problemas de bloqueio).
- Mirrokni et al., *Consistent Hashing with Bounded Loads*, 2018 (contexto do balanceamento).
