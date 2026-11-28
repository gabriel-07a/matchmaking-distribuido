package br.edu.ifg.matchmaking.router.engine;

public class EngineMock implements EngineClient {

    @Override
    public ResultadoEnqueue enqueue(int partitionId, String ticketId, String playerId, int mmr) {
        return ResultadoEnqueue.ACCEPTED;
    }
}