package br.edu.ifg.matchmaking.router.ws;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class TicketIdsTest {

    @Test
    void cadaIdEhDiferente() {
        assertNotEquals(TicketIds.novo(), TicketIds.novo());
    }

    @Test
    void idTemFormatoUuid() {
        String id = TicketIds.novo();
        assertEquals(36, id.length());
    }
}