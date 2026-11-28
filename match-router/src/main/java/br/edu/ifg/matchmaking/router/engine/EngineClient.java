package br.edu.ifg.matchmaking.router.engine;

public interface EngineClient {

    ResultadoEnqueue enqueue(int partitionId, String ticketId, String playerId, int mmr);

    enum ResultadoEnqueue {
        ACCEPTED,
        DUPLICATE,
        ALREADY_QUEUED,
        IN_MATCH,
        PENALIZED,
        NOT_PRIMARY
    }
}