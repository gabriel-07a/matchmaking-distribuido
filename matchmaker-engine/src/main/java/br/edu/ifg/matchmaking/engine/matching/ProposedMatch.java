package br.edu.ifg.matchmaking.engine.matching;

import br.edu.ifg.matchmaking.engine.domain.Ticket;

import java.util.List;

/** Sala proposta pelo MatchFinder, antes do Ready Check. Tickets em ordem de MMR. */
public record ProposedMatch(List<Ticket> tickets){
    public ProposedMatch{
        tickets = List.copyOf(tickets);
        if(tickets.isEmpty()){
            throw new IllegalArgumentException("a match needs at least one ticket");
        }
    }

    public int mmrSpread(){
        int min = tickets.stream().mapToInt(Ticket::mmr).min().orElseThrow();
        int max = tickets.stream().mapToInt(Ticket::mmr).max().orElseThrow();
        return max - min;
    }
}
