package br.edu.ifg.matchmaking.router.engine;

import br.edu.ifg.matchmaking.contracts.v1.EnqueueRequest;
import br.edu.ifg.matchmaking.contracts.v1.EnqueueResponse;
import br.edu.ifg.matchmaking.contracts.v1.EnqueueStatus;
import br.edu.ifg.matchmaking.contracts.v1.MatchmakingServiceGrpc;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;

public class EngineGrpc implements EngineClient, AutoCloseable {

    private final ManagedChannel canal;
    private final MatchmakingServiceGrpc.MatchmakingServiceBlockingStub stub;

    public EngineGrpc(String endereco) {
        this.canal = ManagedChannelBuilder.forTarget(endereco).usePlaintext().build();
        this.stub = MatchmakingServiceGrpc.newBlockingStub(canal);
    }

    @Override
    public ResultadoEnqueue enqueue(int partitionId, String ticketId, String playerId, int mmr) {
        EnqueueRequest requisicao = EnqueueRequest.newBuilder()
                .setPartitionId(partitionId)
                .setTicketId(ticketId)
                .setPlayerId(playerId)
                .setMmr(mmr)
                .build();

        EnqueueResponse resposta = stub.enqueue(requisicao);
        return traduzir(resposta.getStatus());
    }

    private ResultadoEnqueue traduzir(EnqueueStatus status) {
        return switch (status) {
            case ENQUEUE_STATUS_ACCEPTED -> ResultadoEnqueue.ACCEPTED;
            case ENQUEUE_STATUS_DUPLICATE -> ResultadoEnqueue.DUPLICATE;
            case ENQUEUE_STATUS_ALREADY_QUEUED -> ResultadoEnqueue.ALREADY_QUEUED;
            case ENQUEUE_STATUS_IN_MATCH -> ResultadoEnqueue.IN_MATCH;
            case ENQUEUE_STATUS_PENALIZED -> ResultadoEnqueue.PENALIZED;
            case ENQUEUE_STATUS_NOT_PRIMARY -> ResultadoEnqueue.NOT_PRIMARY;
            default -> throw new IllegalStateException("status do engine desconhecido: " + status);
        };
    }
    public ManagedChannel canal() {
        return canal;
    }

    @Override
    public void close() throws InterruptedException {

        canal.shutdown();
    }
}
