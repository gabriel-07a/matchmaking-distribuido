package br.edu.ifg.matchmaking.engine.server;

import br.edu.ifg.matchmaking.contracts.v1.EnqueueRequest;
import br.edu.ifg.matchmaking.contracts.v1.EnqueueStatus;
import br.edu.ifg.matchmaking.contracts.v1.GetLoadRequest;
import br.edu.ifg.matchmaking.contracts.v1.LoadReport;
import br.edu.ifg.matchmaking.contracts.v1.MatchmakingEvent;
import br.edu.ifg.matchmaking.contracts.v1.MatchmakingServiceGrpc;
import br.edu.ifg.matchmaking.contracts.v1.SubscribeEventsRequest;
import br.edu.ifg.matchmaking.engine.domain.MatchmakingConfig;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Teste de ponta a ponta da engine: sobe o servidor gRPC de verdade numa porta
 * livre e conversa com ele como o router faria (cliente gRPC real, pela rede local)
 */
class EngineServerTest {

    private EngineNode node;
    private Server server;
    private ManagedChannel channel;
    private MatchmakingServiceGrpc.MatchmakingServiceBlockingStub blocking;

    @BeforeEach
    void startEngine() throws Exception {
        // Varredura a cada 100 ms (em vez de 500) para o teste rodar rápido
        // cluster de 1 engine: sem replicação, aqui o teste é só do contrato com o router
        // (a replicação é testada no FailoverTest)
        EngineSettings settings = new EngineSettings("engine-0", 0, 0, 1, Duration.ofMillis(100),
                "", Duration.ofMillis(100), Duration.ofMillis(400));
        EventHub events = new EventHub();
        node = new EngineNode(settings, MatchmakingConfig.DEFAULT, events);

        // porta 0 = o sistema escolhe uma porta livre (evita conflito com outra engine rodando)
        server = ServerBuilder.forPort(0)
                .addService(new MatchmakingServiceImpl(node, events))
                .build()
                .start();
        node.start();

        channel = ManagedChannelBuilder.forAddress("localhost", server.getPort()).usePlaintext().build();
        blocking = MatchmakingServiceGrpc.newBlockingStub(channel);
    }

    @AfterEach
    void stopEngine() {
        channel.shutdownNow();
        server.shutdownNow();
        node.close();
    }

    private EnqueueRequest request(String ticketId, String playerId, int mmr) {
        return EnqueueRequest.newBuilder()
                .setPartitionId(0)
                .setTicketId(ticketId)
                .setPlayerId(playerId)
                .setMmr(mmr)
                .build();
    }

    @Test
    void fivePlayersBecomeAMatchFoundEvent() throws Exception {
        // abre o stream de eventos igual o router faz, os eventos caem nessa fila
        BlockingQueue<MatchmakingEvent> received = new LinkedBlockingQueue<>();
        MatchmakingServiceGrpc.newStub(channel).subscribeEvents(
                SubscribeEventsRequest.newBuilder().setSubscriberId("test-router").build(),
                new StreamObserver<>() {
                    @Override public void onNext(MatchmakingEvent event) { received.add(event); }
                    @Override public void onError(Throwable error) { }
                    @Override public void onCompleted() { }
                });
        Thread.sleep(200); // dá tempo da inscrição chegar antes da sala ser formada

        for (int i = 0; i < 5; i++) {
            assertEquals(EnqueueStatus.ENQUEUE_STATUS_ACCEPTED,
                    blocking.enqueue(request("t" + i, "p" + i, 500 + i)).getStatus());
        }

        // a varredura forma a sala e o MatchFound chega pelo stream
        MatchmakingEvent event = received.poll(3, TimeUnit.SECONDS);
        assertNotNull(event, "nenhum MatchFound recebido");
        assertTrue(event.hasMatchFound());
        assertEquals(5, event.getMatchFound().getPlayersCount());
        assertEquals(0, event.getPartitionId());
    }

    @Test
    void retryWithSameTicketIsDuplicate() {
        blocking.enqueue(request("t1", "p1", 500));

        assertEquals(EnqueueStatus.ENQUEUE_STATUS_DUPLICATE,
                blocking.enqueue(request("t1", "p1", 500)).getStatus());
    }

    @Test
    void getLoadReportsQueuedTickets() {
        blocking.enqueue(request("t1", "p1", 500));
        blocking.enqueue(request("t2", "p2", 1500)); // longe demais para parear com o primeiro

        LoadReport load = blocking.getLoad(GetLoadRequest.getDefaultInstance());

        assertEquals("engine-0", load.getEngineId());
        assertEquals(2.0, load.getLoadScore()); // carga medida: 2 tickets esperando
    }

    @Test
    void invalidRequestIsRejectedWithInvalidArgument() {
        StatusRuntimeException error = assertThrows(StatusRuntimeException.class,
                () -> blocking.enqueue(request("", "p1", 500)));

        assertEquals(Status.Code.INVALID_ARGUMENT, error.getStatus().getCode());
    }
}
