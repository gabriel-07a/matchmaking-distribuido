package br.edu.ifg.matchmaking.engine.matching;

import br.edu.ifg.matchmaking.engine.domain.MatchmakingConfig;
import br.edu.ifg.matchmaking.engine.domain.Ticket;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class MatchFinderTest {

    private static final Instant T0 = Instant.parse("2026-01-01T00:00:00Z");
    private final MatchFinder finder = new MatchFinder(MatchmakingConfig.DEFAULT);
    private int seq = 0;

    private Ticket ticket(int mmr, int secondsAfterT0) {
        seq++;
        return new Ticket("t" + seq, "p" + seq, mmr, T0.plusSeconds(secondsAfterT0));
    }

    private static List<Integer> mmrs(ProposedMatch match) {
        return match.tickets().stream().map(Ticket::mmr).toList();
    }

    @Test
    void lessThanFivePlayersFormsNoMatch() {
        List<Ticket> queued = List.of(ticket(1000, 0), ticket(1000, 0), ticket(1000, 0), ticket(1000, 0));

        assertTrue(finder.findMatches(queued, T0).isEmpty());
    }

    @Test
    void fiveClosePlayersFormOneMatch() {
        List<Ticket> queued = List.of(
                ticket(1000, 0), ticket(1010, 0), ticket(1020, 0), ticket(1030, 0), ticket(1040, 0));

        List<ProposedMatch> matches = finder.findMatches(queued, T0);

        assertEquals(1, matches.size());
        assertEquals(List.of(1000, 1010, 1020, 1030, 1040), mmrs(matches.get(0)));
    }

    @Test
    void windowGrowsWhilePlayersWait() {
        List<Ticket> queued = List.of(
                ticket(1000, 0), ticket(1030, 0), ticket(1060, 0), ticket(1090, 0), ticket(1120, 0));

        // Acabaram de entrar: janela ±50, ninguém tem 4 vizinhos tão perto.
        assertTrue(finder.findMatches(queued, T0).isEmpty());

        // 15 s depois: janela ±125, a âncora (1000) alcança até 1125.
        assertEquals(1, finder.findMatches(queued, T0.plusSeconds(15)).size());
    }

    @Test
    void picksTightestGroupAroundAnchor() {
        Ticket anchor = ticket(1000, 0);
        List<Ticket> queued = List.of(anchor,
                ticket(900, 1), ticket(990, 1), ticket(995, 1),
                ticket(1005, 1), ticket(1010, 1), ticket(1100, 1));

        // Âncora esperou 20 s: janela ±150, todos os 7 são candidatos.
        List<ProposedMatch> matches = finder.findMatches(queued, T0.plusSeconds(20));

        assertEquals(List.of(990, 995, 1000, 1005, 1010), mmrs(matches.get(0)));
        assertEquals(20, matches.get(0).mmrSpread());
    }

    @Test
    void lonelyOldPlayerDoesNotBlockOthers() {
        List<Ticket> queued = List.of(
                ticket(3000, 0), // o mais antigo, mas sem ninguém por perto
                ticket(1000, 1), ticket(1000, 1), ticket(1000, 1), ticket(1000, 1), ticket(1000, 1));

        List<ProposedMatch> matches = finder.findMatches(queued, T0.plusSeconds(2));

        assertEquals(1, matches.size());
        assertFalse(mmrs(matches.get(0)).contains(3000));
    }

    @Test
    void noTicketEndsUpInTwoMatches() {
        List<Ticket> queued = List.of(
                ticket(1000, 0), ticket(1010, 0), ticket(1020, 0), ticket(1030, 0), ticket(1040, 0),
                ticket(1050, 0), ticket(1060, 0), ticket(1070, 0), ticket(1080, 0), ticket(1090, 0));

        List<ProposedMatch> matches = finder.findMatches(queued, T0);

        assertEquals(2, matches.size());
        Set<String> used = new HashSet<>();
        for (ProposedMatch match : matches) {
            for (Ticket t : match.tickets()) {
                assertTrue(used.add(t.ticketId()), "ticket em duas salas: " + t.ticketId());
            }
        }
        assertEquals(10, used.size());
    }

    @Test
    void findMatchesDoesNotChangeTheInput() {
        List<Ticket> queued = new java.util.ArrayList<>(List.of(
                ticket(1000, 0), ticket(1010, 0), ticket(1020, 0), ticket(1030, 0), ticket(1040, 0)));

        finder.findMatches(queued, T0);

        // Função pura: quem tira os tickets da fila é quem chama (ver PartitionQueue.removeAll).
        assertEquals(5, queued.size());
    }
}
