package br.edu.ifg.matchmaking.router.ws;

import java.util.UUID;

public final class TicketIds {

    private TicketIds() {
    }

    public static String novo() {
        return UUID.randomUUID().toString();
    }
}