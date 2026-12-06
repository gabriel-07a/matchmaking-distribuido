package br.edu.ifg.matchmaking.engine.adapter;

import br.edu.ifg.matchmaking.contracts.v1.EnqueueRequest;
import br.edu.ifg.matchmaking.contracts.v1.EnqueueResponse;
import br.edu.ifg.matchmaking.contracts.v1.MatchmakingServiceGrpc;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.stub.StreamObserver;

import java.io.IOException;

public class ServidorAdaptador {

    public static void main(String[] args) throws IOException, InterruptedException {
        int porta = Integer.parseInt(System.getenv().getOrDefault("ENGINE_PORTA", "9090"));
        EngineAdaptador adaptador = new EngineAdaptador();

        Server servidor = ServerBuilder.forPort(porta)
                .addService(new Servico(adaptador))
                .build()
                .start();

        System.out.println("engine adaptador ouvindo na porta " + porta);
        servidor.awaitTermination();
    }

    static class Servico extends MatchmakingServiceGrpc.MatchmakingServiceImplBase {

        private final EngineAdaptador adaptador;

        Servico(EngineAdaptador adaptador) {
            this.adaptador = adaptador;
        }

        @Override
        public void enqueue(EnqueueRequest requisicao, StreamObserver<EnqueueResponse> resposta) {
            System.out.println("enqueue playerId=" + requisicao.getPlayerId() + " partition=" + requisicao.getPartitionId());
            resposta.onNext(adaptador.enqueue(requisicao));
            resposta.onCompleted();
        }
    }
}