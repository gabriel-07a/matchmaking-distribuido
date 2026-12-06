package br.edu.ifg.matchmaking.engine.queue;

import br.edu.ifg.matchmaking.engine.domain.Ticket;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PartitionQueueTest {

    private static final Instant T0 = Instant.parse("2026-01-01T00:00:00Z");
    private final PartitionQueue queue = new PartitionQueue(0);

    @Test
    void acceptsNewTicket() {
        assertEquals(EnqueueOutcome.ACCEPTED, queue.enqueue(new Ticket("t1", "p1", 500, T0)));
        assertEquals(1, queue.size());
        assertTrue(queue.isQueued("p1"));
    }

    @Test
    void sameTicketTwiceIsDuplicate() {
        Ticket ticket = new Ticket("t1", "p1", 500, T0);
        queue.enqueue(ticket);

        assertEquals(EnqueueOutcome.DUPLICATE, queue.enqueue(ticket));
        assertEquals(1, queue.size());
    }

    @Test
    void playerWithAnotherTicketIsAlreadyQueued() {
        queue.enqueue(new Ticket("t1", "p1", 500, T0));

        assertEquals(EnqueueOutcome.ALREADY_QUEUED, queue.enqueue(new Ticket("t2", "p1", 500, T0)));
        assertEquals(1, queue.size());
    }

    @Test
    void ticketIdReusedByAnotherPlayerIsRejected() {
        queue.enqueue(new Ticket("t1", "p1", 500, T0));

        assertThrows(IllegalArgumentException.class,
                () -> queue.enqueue(new Ticket("t1", "p2", 500, T0)));
    }

    @Test
    void staleRemoveDoesNotTouchNewerTicket() {
        queue.enqueue(new Ticket("old", "p1", 500, T0));
        queue.remove("old");
        queue.enqueue(new Ticket("new", "p1", 500, T0.plusSeconds(10)));

        assertTrue(queue.remove("old").isEmpty()); // Leave atrasado
        assertTrue(queue.isQueued("p1"));
        assertTrue(queue.find("new").isPresent());
    }

    @Test
    void removeAllTakesOutEveryTicketOfAMatch() {
        Ticket a = new Ticket("t1", "p1", 500, T0);
        Ticket b = new Ticket("t2", "p2", 510, T0);
        Ticket c = new Ticket("t3", "p3", 520, T0);
        queue.enqueue(a);
        queue.enqueue(b);
        queue.enqueue(c);

        queue.removeAll(List.of(a, b));

        assertEquals(1, queue.size());
        assertFalse(queue.isQueued("p1"));
        assertFalse(queue.isQueued("p2"));
        assertTrue(queue.isQueued("p3"));
    }

    @Test
    void playersWithSameMmrAreKeptApart() {
        queue.enqueue(new Ticket("t1", "p1", 1000, T0));
        queue.enqueue(new Ticket("t2", "p2", 1000, T0));

        // Se a ordem fosse só por MMR, o Set acharia os dois iguais e um sumiria.
        assertEquals(2, queue.snapshot().size());
    }

    @Test
    void snapshotIsOrderedByMmr() {
        queue.enqueue(new Ticket("t1", "p1", 900, T0));
        queue.enqueue(new Ticket("t2", "p2", 100, T0));
        queue.enqueue(new Ticket("t3", "p3", 500, T0));

        List<Integer> mmrs = queue.snapshot().stream().map(Ticket::mmr).toList();
        assertEquals(List.of(100, 500, 900), mmrs);
    }
}
