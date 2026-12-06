package br.edu.ifg.matchmaking.engine.adapter;

import br.edu.ifg.matchmaking.contracts.v1.EnqueueRequest;
import br.edu.ifg.matchmaking.contracts.v1.EnqueueResponse;
import br.edu.ifg.matchmaking.contracts.v1.EnqueueStatus;
import br.edu.ifg.matchmaking.engine.domain.Ticket;
import br.edu.ifg.matchmaking.engine.queue.EnqueueOutcome;
import br.edu.ifg.matchmaking.engine.queue.PartitionQueue;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Adaptador: traduz o contrato gRPC (matchmaking.proto) para a fila do
 * matchmaker-engine. Não altera nenhum código do engine; só o usa.
 * Baseado no commit de referência 6c268ef do matchmaker-engine.
 */
public class EngineAdaptador {

    private final Map<Integer, PartitionQueue> filas = new ConcurrentHashMap<>();

    public EnqueueResponse enqueue(EnqueueRequest requisicao) {
        PartitionQueue fila = filas.computeIfAbsent(
                requisicao.getPartitionId(),
                PartitionQueue::new);

        Ticket ticket = new Ticket(
                requisicao.getTicketId(),
                requisicao.getPlayerId(),
                requisicao.getMmr(),
                Instant.now());

        EnqueueOutcome resultado = fila.enqueue(ticket);

        return EnqueueResponse.newBuilder()
                .setStatus(traduzir(resultado))
                .build();
    }

    static EnqueueStatus traduzir(EnqueueOutcome resultado) {
        return switch (resultado) {
            case ACCEPTED -> EnqueueStatus.ENQUEUE_STATUS_ACCEPTED;
            case DUPLICATE -> EnqueueStatus.ENQUEUE_STATUS_DUPLICATE;
            case ALREADY_QUEUED -> EnqueueStatus.ENQUEUE_STATUS_ALREADY_QUEUED;
        };
    }
}