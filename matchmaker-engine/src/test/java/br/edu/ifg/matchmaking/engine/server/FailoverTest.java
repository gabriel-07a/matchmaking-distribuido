package br.edu.ifg.matchmaking.engine.server;

import br.edu.ifg.matchmaking.contracts.v1.EnqueueRequest;
import br.edu.ifg.matchmaking.contracts.v1.EnqueueResponse;
import br.edu.ifg.matchmaking.contracts.v1.EnqueueStatus;
import br.edu.ifg.matchmaking.contracts.v1.GetLoadRequest;
import br.edu.ifg.matchmaking.contracts.v1.MatchmakingEvent;
import br.edu.ifg.matchmaking.contracts.v1.MatchmakingServiceGrpc;
import br.edu.ifg.matchmaking.contracts.v1.PartitionStatus;
import br.edu.ifg.matchmaking.contracts.v1.Role;
import br.edu.ifg.matchmaking.contracts.v1.SubscribeEventsRequest;
import br.edu.ifg.matchmaking.engine.domain.MatchmakingConfig;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * teste da tolerância a falhas com duas engines de verdade na mesma máquina
 * (engine-0 replica pra engine-1 e a engine-1 replica pra engine-0, um anel de 2)
 * heartbeat de 100 ms e timeout de 400 ms pra rodar rápido, no cluster é 500 ms e 2 s
 *
 * o roteiro é o mesmo da demo:
 *   1 3 jogadores entram na engine-0 e a cópia aparece na engine-1
 *   2 a engine-0 cai
 *   3 a engine-1 assume a partição 0 com época 2 sem perder os 3 jogadores
 *   4 mais 2 jogadores entram na engine-1 e sai a sala com os 5
 *   5 a engine-0 volta (zumbi) e descobre q foi substituída, recusa com NOT_PRIMARY
 */
class FailoverTest {

    private static final Duration HEARTBEAT = Duration.ofMillis(100);
    private static final Duration TIMEOUT = Duration.ofMillis(400);

    // uma engine rodando: o estado, o servidor gRPC e um cliente pra conversar com ela
    private record Running(EngineNode node, Server server, ManagedChannel channel) {
        MatchmakingServiceGrpc.MatchmakingServiceBlockingStub client() {
            return MatchmakingServiceGrpc.newBlockingStub(channel);
        }

        void stop() {
            channel.shutdownNow();
            server.shutdownNow();
            node.close();
        }
    }

    private final List<Running> running = new ArrayList<>();

    @AfterEach
    void stopAll() {
        running.forEach(Running::stop);
    }

    // porta livre pra cada engine, precisa saber antes pq uma aponta pra outra
    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private Running start(int index, int port, int backupPort) throws IOException {
        EngineSettings settings = new EngineSettings("engine-" + index, index, port, 2, Duration.ofMillis(100),
                "localhost:" + backupPort, HEARTBEAT, TIMEOUT);
        EventHub events = new EventHub();
        EngineNode node = new EngineNode(settings, MatchmakingConfig.DEFAULT, events);
        Server server = ServerBuilder.forPort(port)
                .addService(new MatchmakingServiceImpl(node, events))
                .addService(new PeerServiceImpl(node))
                .build()
                .start();
        node.start();
        ManagedChannel channel = ManagedChannelBuilder.forAddress("localhost", port).usePlaintext().build();
        Running engine = new Running(node, server, channel);
        running.add(engine);
        return engine;
    }

    private static EnqueueResponse enqueue(Running engine, String id, int mmr) {
        return engine.client().enqueue(EnqueueRequest.newBuilder()
                .setPartitionId(0)
                .setTicketId("t-" + id)
                .setPlayerId("p-" + id)
                .setMmr(mmr)
                .build());
    }

    // como a partição 0 aparece no GetLoad dessa engine
    private static Optional<PartitionStatus> partition0(Running engine) {
        return engine.client().getLoad(GetLoadRequest.getDefaultInstance()).getPartitionsList().stream()
                .filter(p -> p.getPartitionId() == 0)
                .findFirst();
    }

    // espera uma condição ficar verdadeira, falha se demorar mais q o limite
    private static void await(String what, BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                fail("timed out waiting for: " + what);
            }
            Thread.sleep(50);
        }
    }

    @Test
    void backupTakesOverWithoutLosingPlayersAndZombieStepsDown() throws Exception {
        int port0 = freePort();
        int port1 = freePort();
        Running engine0 = start(0, port0, port1);
        Running engine1 = start(1, port1, port0);

        // a engine-0 só vira primária dps de confirmar com a backup
        await("engine-0 primary of group 0",
                () -> partition0(engine0).map(p -> p.getRole() == Role.ROLE_PRIMARY).orElse(false));

        // 1 três jogadores (sala precisa de 5, então ficam esperando na fila)
        for (int i = 0; i < 3; i++) {
            assertEquals(EnqueueStatus.ENQUEUE_STATUS_ACCEPTED, enqueue(engine0, "a" + i, 1000 + i).getStatus());
        }
        // a replicação é síncrona: assim q o Enqueue respondeu, a cópia já está na engine-1
        PartitionStatus copy = partition0(engine1).orElseThrow();
        assertEquals(Role.ROLE_BACKUP, copy.getRole());
        assertEquals(3, copy.getQueuedTickets());

        // 2 engine-0 cai
        engine0.stop();
        running.remove(engine0);

        // 3 engine-1 percebe pelo silêncio do heartbeat e assume com época 2
        await("engine-1 takes over group 0",
                () -> partition0(engine1).map(p -> p.getRole() == Role.ROLE_PRIMARY).orElse(false));
        PartitionStatus takenOver = partition0(engine1).orElseThrow();
        assertEquals(2, takenOver.getEpoch());
        assertEquals(3, takenOver.getQueuedTickets()); // ninguém perdeu o lugar

        // 4 mais 2 jogadores na engine-1 e a sala sai com os 5, já na época nova
        BlockingQueue<MatchmakingEvent> events = new LinkedBlockingQueue<>();
        MatchmakingServiceGrpc.newStub(engine1.channel()).subscribeEvents(
                SubscribeEventsRequest.newBuilder().setSubscriberId("test-router").build(),
                new StreamObserver<>() {
                    @Override public void onNext(MatchmakingEvent event) { events.add(event); }
                    @Override public void onError(Throwable error) { }
                    @Override public void onCompleted() { }
                });
        Thread.sleep(200); // tempo da inscrição chegar
        for (int i = 0; i < 2; i++) {
            assertEquals(EnqueueStatus.ENQUEUE_STATUS_ACCEPTED, enqueue(engine1, "b" + i, 1010 + i).getStatus());
        }
        MatchmakingEvent match = events.poll(3, TimeUnit.SECONDS);
        assertNotNull(match, "no MatchFound after failover");
        assertEquals(5, match.getMatchFound().getPlayersCount());
        assertEquals(2, match.getEpoch());

        // 5 engine-0 volta zerada com época 1, a engine-1 recusa e ela se rebaixa
        Running zombie = start(0, freePort(), port1);
        await("restarted engine-0 steps down", () -> {
            EnqueueResponse response = enqueue(zombie, "z", 1000);
            return response.getStatus() == EnqueueStatus.ENQUEUE_STATUS_NOT_PRIMARY
                    && response.getPrimaryEngineId().equals("engine-1");
        });
    }
}
