package br.edu.ifg.matchmaking.router.engine;

import br.edu.ifg.matchmaking.contracts.v1.MatchmakingEvent;
import br.edu.ifg.matchmaking.contracts.v1.MatchmakingServiceGrpc;
import br.edu.ifg.matchmaking.contracts.v1.SubscribeEventsRequest;
import io.grpc.ManagedChannel;
import io.grpc.stub.StreamObserver;

import java.util.function.Consumer;

public class ClienteEventos {

    private final MatchmakingServiceGrpc.MatchmakingServiceStub stub;
    private volatile boolean assinado = false;

    public ClienteEventos(ManagedChannel canal) {
        this.stub = MatchmakingServiceGrpc.newStub(canal);
    }

    public synchronized void assinarSeNecessario(String subscriberId, Consumer<MatchmakingEvent> aoReceber) {
        if (assinado) {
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
                System.out.println("stream de eventos caiu: " + erro.getMessage());
                assinado = false;
            }

            @Override
            public void onCompleted() {
                System.out.println("stream de eventos encerrado pelo engine");
                assinado = false;
            }
        });
    }
}