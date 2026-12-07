package br.edu.ifg.matchmaking.router.engine;

public class EngineMockPorId implements EngineClient {

    @Override
    public ResultadoEnqueue enqueue(int partitionId, String ticketId, String playerId, int mmr) {
        return switch (playerId) {
            case "dup" -> ResultadoEnqueue.DUPLICATE;
            case "np" -> ResultadoEnqueue.NOT_PRIMARY;
            case "aq" -> ResultadoEnqueue.ALREADY_QUEUED;
            case "em" -> ResultadoEnqueue.IN_MATCH;
            case "pen" -> ResultadoEnqueue.PENALIZED;
            default -> ResultadoEnqueue.ACCEPTED;
        };
    }
}