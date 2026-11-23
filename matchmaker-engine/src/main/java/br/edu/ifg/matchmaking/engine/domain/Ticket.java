package br.edu.ifg.matchmaking.engine.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * Um pedido de partida na fila. Imutável: pode ser lido por várias threads,
 * copiado para o backup e colocado no snapshot sem medo de alguém alterá-lo.
 *
 * @param ticketId   id do pedido (chave de idempotência: Enqueue repetido não duplica)
 * @param playerId   id do jogador (um jogador só pode ter um ticket ativo)
 * @param mmr        rank do jogador
 * @param enqueuedAt hora de entrada; preservada quando ele volta ao topo após o Ready Check
 */
public record Ticket(String ticketId, String playerId, int mmr, Instant enqueuedAt) {
    //usei o instant pq ele evita possíveis problemas com fuso horário e guarda o ponto exato do tempo
    //esse construtor é meio diferente pq ele é um construtor 'compacto' lançado para os records no java
    public Ticket{
        //esses métodos bloqueiam de cara a passagem de parâmetros nulos
        Objects.requireNonNull(ticketId, "ticketId");
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(enqueuedAt, "enqueuedAt");
        // bloqueamos números negativos
        if(mmr < 0){
            throw new IllegalArgumentException("MMR cannot be negative: " + mmr);
        }
    }

    public MmrBand band() {
        return MmrBand.of(mmr);
    }
    //devolve o tempo de espera do jogador na fila
    //foi usado o Duration pois ele representa um intervalo de tempo, nesse caso o intervalo entre dois instantes
    public Duration waitingTime(Instant now) {
        return Duration.between(enqueuedAt, now);
    }
}
