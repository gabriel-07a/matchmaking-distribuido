package br.edu.ifg.matchmaking.router.engine;

import br.edu.ifg.matchmaking.contracts.v1.MatchmakingEvent;
import br.edu.ifg.matchmaking.contracts.v1.MatchmakingServiceGrpc;
import br.edu.ifg.matchmaking.contracts.v1.SubscribeEventsRequest;
import io.grpc.ManagedChannel;
import io.grpc.stub.StreamObserver;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

public class ClienteEventos {

    private final MatchmakingServiceGrpc.MatchmakingServiceStub stub;
    private final ScheduledExecutorService reconexao = Executors.newSingleThreadScheduledExecutor();
    private volatile boolean assinado = false;
    private volatile String subscriberId;
    private volatile Consumer<MatchmakingEvent> aoReceber;

    public ClienteEventos(ManagedChannel canal) {
        this.stub = MatchmakingServiceGrpc.newStub(canal);
    }

    public synchronized void assinarSeNecessario(String subscriberId, Consumer<MatchmakingEvent> aoReceber) {
        this.subscriberId = subscriberId;
        this.aoReceber = aoReceber;
        if (assinado) {
            return;
        }
        abrir();
    }

    private synchronized void abrir() {
        if (assinado || aoReceber == null) {
            return;
        }
        assinado = true;

        SubscribeEventsRequest requisicao = SubscribeEventsRequest.newBuilder()
                .setSubscriberId(subscriberId)
                .build();

        stub.subscribeEvents(requisicao, new StreamObserver<MatchmakingEvent>() {
            @Override
            public void onNext(MatchmakingEvent evento) {
                aoReceber.accept(evento);
            }

            @Override
            public void onError(Throwable erro) {
                System.out.println("stream de eventos caiu: " + erro.getMessage() + "; reassinando em 1 s");
                cair();
            }

            @Override
            public void onCompleted() {
                System.out.println("stream de eventos encerrado pelo engine; reassinando em 1 s");
                cair();
            }
        });
    }

    // marca como não assinado e agenda nova tentativa, sem depender de um JOIN
    private void cair() {
        assinado = false;
        reconexao.schedule(this::abrir, 1, TimeUnit.SECONDS);
    }

    public void close() {
        reconexao.shutdownNow();
    }
}