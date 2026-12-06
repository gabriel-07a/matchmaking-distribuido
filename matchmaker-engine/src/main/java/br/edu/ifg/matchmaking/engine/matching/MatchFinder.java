package br.edu.ifg.matchmaking.engine.matching;


import br.edu.ifg.matchmaking.engine.domain.MatchmakingConfig;
import br.edu.ifg.matchmaking.engine.domain.Ticket;

import java.time.Instant;
import java.util.*;

/**
 * Pareamento por janela deslizante (ADR-0009).
 *
 * Para cada âncora, do ticket mais antigo para o mais novo:
 *  1. calcula a janela permitida da âncora (±50, cresce com a espera, até ±400);
 *  2. pega os tickets dentro de [mmr - janela, mmr + janela], em ordem de MMR;
 *  3. entre os grupos de 5 tickets CONSECUTIVOS que contêm a âncora, escolhe
 *     o de menor diferença entre maior e menor MMR.
 *
 * É uma função pura: não altera a fila, só devolve as salas propostas.
 */
public final class MatchFinder {
    private final MatchmakingConfig config;

    public MatchFinder(MatchmakingConfig config){
        this.config = Objects.requireNonNull(config, "config");
    }

    public List<ProposedMatch> findMatches(Collection<Ticket> queued, Instant now){
        int size = config.playersPerMatch();

        NavigableSet<Ticket> available = new TreeSet<>(Ticket.BY_MMR);
        available.addAll(queued);
        // ordeno pelos mais velhos para garantir que eles vão ter prioridade
        List<Ticket> anchors = new ArrayList<>(queued);
        anchors.sort(Ticket.BY_AGE);

        List<ProposedMatch> matches = new ArrayList<>();
        for(Ticket anchor : anchors){
            if(available.size() < size){
                break;
            }

            if(!available.contains(anchor)){
                continue;
            }
            List<Ticket> best = bestGroupAround(anchor, available, now, size);
            if(best != null) {
                available.removeAll(best);
                matches.add(new ProposedMatch(best));
            }
        }
        return  matches;
    }

    private List<Ticket> bestGroupAround(Ticket anchor, NavigableSet<Ticket> available, Instant now, int size){
        int window = config.windowFor(anchor.waitingTime(now));

        List<Ticket> candidates = new ArrayList<>(available.subSet(
                probe(anchor.mmr() - window), true,
                probe(anchor.mmr() + window + 1), false));
        if(candidates.size() < size){
            return null;
        }

        int anchorIndex = candidates.indexOf(anchor);
        int firstStart = Math.max(0, anchorIndex - (size -1 ));
        int lastStart = Math.min(anchorIndex, candidates.size() - size);

        List<Ticket> best = null;
        int bestSpread = Integer.MAX_VALUE;
        for(int start = firstStart; start <= lastStart; start++){
            List<Ticket> group = candidates.subList(start, start + size);
            int spread = group.get(size - 1).mmr() - group.get(0).mmr();
            if(spread < bestSpread){
                bestSpread = spread;
                best = group;
            }
        }
        return best == null ? null : List.copyOf(best);
    }

    /**
     * Ticket "de mentira" usado só como limite na busca por intervalo
     * com Instant.MIN ele fica antes de todos os tickets reais daquele MMR.
     */
    private static Ticket probe(int mmr){
        return new Ticket("", "", Math.max(0, mmr), Instant.MIN);
    }
}
