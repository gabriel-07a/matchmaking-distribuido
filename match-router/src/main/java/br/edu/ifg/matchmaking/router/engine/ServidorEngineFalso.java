package br.edu.ifg.matchmaking.router.engine;

import br.edu.ifg.matchmaking.contracts.v1.EnqueueRequest;
import br.edu.ifg.matchmaking.contracts.v1.EnqueueResponse;
import br.edu.ifg.matchmaking.contracts.v1.EnqueueStatus;
import br.edu.ifg.matchmaking.contracts.v1.GetLoadRequest;
import br.edu.ifg.matchmaking.contracts.v1.LoadReport;
import br.edu.ifg.matchmaking.contracts.v1.MatchFound;
import br.edu.ifg.matchmaking.contracts.v1.MatchPlayer;
import br.edu.ifg.matchmaking.contracts.v1.MatchmakingEvent;
import br.edu.ifg.matchmaking.contracts.v1.MatchmakingServiceGrpc;
import br.edu.ifg.matchmaking.contracts.v1.PartitionStatus;
import br.edu.ifg.matchmaking.contracts.v1.Role;
import br.edu.ifg.matchmaking.contracts.v1.SubscribeEventsRequest;
import br.edu.ifg.matchmaking.contracts.v1.VoteRequest;
import br.edu.ifg.matchmaking.contracts.v1.VoteResponse;
import br.edu.ifg.matchmaking.contracts.v1.VoteStatus;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

public class ServidorEngineFalso {

    static final int TAMANHO_SALA = 5;
    static final String ENGINE_ID = System.getenv().getOrDefault("ENGINE_ID", "engine-0");
    static final double ENGINE_CARGA = Double.parseDouble(System.getenv().getOrDefault("ENGINE_CARGA", "10"));


    static final List<StreamObserver<MatchmakingEvent>> assinantes = new CopyOnWriteArrayList<>();
    static final Map<Integer, List<MatchPlayer>> filas = new ConcurrentHashMap<>();
    static int contadorSala = 0;

    public static void main(String[] args) throws IOException, InterruptedException {
        int porta = Integer.parseInt(System.getenv().getOrDefault("ENGINE_PORTA", "9090"));

        Server servidor = ServerBuilder.forPort(porta)
                .addService(new Servico())
                .build()
                .start();

        System.out.println("engine falso ouvindo na porta " + porta);
        servidor.awaitTermination();
    }

    static synchronized void adicionarNaFila(int particao, String playerId, int mmr) {
        List<MatchPlayer> fila = filas.computeIfAbsent(particao, p -> new ArrayList<>());
        fila.add(MatchPlayer.newBuilder().setPlayerId(playerId).setMmr(mmr).build());

        if (fila.size() == TAMANHO_SALA) {
            List<MatchPlayer> jogadores = new ArrayList<>(fila);
            fila.clear();
            contadorSala++;
            String matchId = "sala-" + contadorSala;

            MatchFound partida = MatchFound.newBuilder()
                    .setMatchId(matchId)
                    .addAllPlayers(jogadores)
                    .build();

            MatchmakingEvent evento = MatchmakingEvent.newBuilder()
                    .setEventId(matchId + "-found")
                    .setPartitionId(particao)
                    .setMatchFound(partida)
                    .build();

            System.out.println("sala formada " + matchId + " com " + TAMANHO_SALA + " jogadores na particao " + particao);
            for (StreamObserver<MatchmakingEvent> assinante : assinantes) {
                try {
                    assinante.onNext(evento);
                } catch (Exception e) {
                    assinantes.remove(assinante);
                    System.out.println("assinante removido (stream cancelado)");
                }
            }
        }
    }

    static class Servico extends MatchmakingServiceGrpc.MatchmakingServiceImplBase {

        @Override
        public void enqueue(EnqueueRequest requisicao, StreamObserver<EnqueueResponse> resposta) {
            EnqueueStatus status = switch (requisicao.getPlayerId()) {
                case "dup" -> EnqueueStatus.ENQUEUE_STATUS_DUPLICATE;
                case "np" -> EnqueueStatus.ENQUEUE_STATUS_NOT_PRIMARY;
                case "aq" -> EnqueueStatus.ENQUEUE_STATUS_ALREADY_QUEUED;
                case "em" -> EnqueueStatus.ENQUEUE_STATUS_IN_MATCH;
                case "pen" -> EnqueueStatus.ENQUEUE_STATUS_PENALIZED;
                default -> EnqueueStatus.ENQUEUE_STATUS_ACCEPTED;
            };

            System.out.println("enqueue playerId=" + requisicao.getPlayerId() + " -> " + status);

            if (status == EnqueueStatus.ENQUEUE_STATUS_ACCEPTED) {
                adicionarNaFila(requisicao.getPartitionId(), requisicao.getPlayerId(), requisicao.getMmr());
            }

            resposta.onNext(EnqueueResponse.newBuilder().setStatus(status).build());
            resposta.onCompleted();
        }

        @Override
        public void vote(VoteRequest requisicao, StreamObserver<VoteResponse> resposta) {
            System.out.println("vote matchId=" + requisicao.getMatchId() + " playerId=" + requisicao.getPlayerId() + " accept=" + requisicao.getAccept());
            resposta.onNext(VoteResponse.newBuilder().setStatus(VoteStatus.VOTE_STATUS_RECORDED).build());
            resposta.onCompleted();
        }

        @Override
        public void subscribeEvents(SubscribeEventsRequest requisicao, StreamObserver<MatchmakingEvent> resposta) {
            System.out.println("assinante conectado: " + requisicao.getSubscriberId());
            assinantes.add(resposta);

            if (resposta instanceof ServerCallStreamObserver<MatchmakingEvent> observador) {
                observador.setOnCancelHandler(() -> {
                    assinantes.remove(resposta);
                    System.out.println("assinante cancelado: " + requisicao.getSubscriberId());
                });
            }
        }

        @Override
        public void getLoad(GetLoadRequest requisicao, StreamObserver<LoadReport> resposta) {
            LoadReport relatorio = LoadReport.newBuilder()
                    .setEngineId(ENGINE_ID)
                    .setLoadScore(ENGINE_CARGA)
                    .addPartitions(PartitionStatus.newBuilder()
                            .setPartitionId(0)
                            .setRole(Role.ROLE_PRIMARY)
                            .setEpoch(7)
                            .setQueuedTickets(filas.getOrDefault(0, List.of()).size())
                            .build())
                    .build();

            System.out.println("getLoad -> " + ENGINE_ID + " carga=" + ENGINE_CARGA);
            resposta.onNext(relatorio);
            resposta.onCompleted();
        }
    }
}