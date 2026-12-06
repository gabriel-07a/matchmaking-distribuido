package br.edu.ifg.matchmaking.engine.server;

import br.edu.ifg.matchmaking.contracts.v1.EnqueueRequest;
import br.edu.ifg.matchmaking.contracts.v1.EnqueueResponse;
import br.edu.ifg.matchmaking.contracts.v1.EnqueueStatus;
import br.edu.ifg.matchmaking.contracts.v1.GetLoadRequest;
import br.edu.ifg.matchmaking.contracts.v1.LoadReport;
import br.edu.ifg.matchmaking.contracts.v1.MatchmakingEvent;
import br.edu.ifg.matchmaking.contracts.v1.MatchmakingServiceGrpc;
import br.edu.ifg.matchmaking.contracts.v1.SubscribeEventsRequest;
import br.edu.ifg.matchmaking.engine.domain.Ticket;
import br.edu.ifg.matchmaking.engine.queue.EnqueueOutcome;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;

import java.time.Instant;

/**
 * Implementação do MatchmakingService, o contrato com o router (matchmaking.proto)
 *
 * a classe MatchmakingServiceImplBase é GERADA pelo protoc a partir do .proto, ela
 * tem um metodo para cada "rpc" do service, aqui sobrescrevemos os que a engine já
 * atende, os que não sobrescrevemos (Leave e Vote) respondem sozinhos com o
 * código de erro UNIMPLEMENTED
 *
 * no gRPC em Java o método não "retorna" a resposta, ele recebe um
 * StreamObserver e escreve nele:
 *   onNext(resposta)  manda a resposta
 *   onCompleted()     encerra a chamada com sucesso
 *   onError(status)   encerra com um código de erro do gRPC
 */
public final class MatchmakingServiceImpl extends MatchmakingServiceGrpc.MatchmakingServiceImplBase {

    private final EngineNode node;
    private final EventHub events;

    public MatchmakingServiceImpl(EngineNode node, EventHub events) {
        this.node = node;
        this.events = events;
    }

    /**
     * Enqueue: coloca o jogador na fila
     *   1 valida a entrada, dado inválido é erro de uso, então vai como
     *     código de erro do gRPC (INVALID_ARGUMENT) e não como status de negócio
     *   2 cria o Ticket com a hora de entrada (relógio dessa engine)
     *   3 escolhe o grupo (o próprio ou o de backup se ele já assumiu) e entrega pra ele,
     *     q executa na thread writer e replica pra backup antes de voltar
     *   4 traduz o resultado do domínio pro status do contrato
     *
     * se o router reenviar o mesmo ticket_id (retry dps de timeout) a fila responde
     * DUPLICATE e o jogador não entra duas vezes, isso tbm vale qnd o retry cai na
     * backup dps de um failover, pq ela já tem o ticket
     */
    @Override
    public void enqueue(EnqueueRequest request, StreamObserver<EnqueueResponse> response) {
        if (request.getTicketId().isBlank() || request.getPlayerId().isBlank() || request.getMmr() < 0) {
            response.onError(Status.INVALID_ARGUMENT
                    .withDescription("ticket_id and player_id are required and mmr must be >= 0")
                    .asRuntimeException());
            return;
        }
        try {
            Instant now = Instant.now();
            Ticket ticket = new Ticket(request.getTicketId(), request.getPlayerId(), request.getMmr(), now);
            ReplicaGroup group = node.groupFor(request.getPartitionId());
            EnqueueOutcome outcome = group.enqueue(request.getPartitionId(), ticket);

            response.onNext(EnqueueResponse.newBuilder()
                    .setStatus(ProtoMapper.toProto(outcome))
                    .setEnqueuedAt(ProtoMapper.timestamp(now))
                    .build());
            response.onCompleted();
        } catch (ReplicaGroup.NotPrimaryException e) {
            // esse grupo não é primário aqui (engine subindo ou rebaixada pq outra assumiu)
            // é status de negócio, o router usa o primary_engine_id pra mandar pra engine certa
            response.onNext(EnqueueResponse.newBuilder()
                    .setStatus(EnqueueStatus.ENQUEUE_STATUS_NOT_PRIMARY)
                    .setPrimaryEngineId(e.primaryEngineId())
                    .build());
            response.onCompleted();
        } catch (IllegalArgumentException e) {
            // ex: o mesmo ticket_id usado por dois jogadores diferentes (bug no cliente)
            response.onError(Status.INVALID_ARGUMENT.withDescription(e.getMessage()).asRuntimeException());
        }
    }

    // GetLoad: carga e papel dessa engine, pro balanceador do router
    @Override
    public void getLoad(GetLoadRequest request, StreamObserver<LoadReport> response) {
        response.onNext(node.loadReport());
        response.onCompleted();
    }

    /**
     * SubscribeEvents: o router abre um stream pra receber eventos
     * diferente dos outros métodos aqui NÃO chama onCompleted(), o stream fica
     * aberto enquanto o router estiver conectado, o EventHub guarda o observer e
     * a cada sala formada escreve o MatchFound nele
     */
    @Override
    public void subscribeEvents(SubscribeEventsRequest request, StreamObserver<MatchmakingEvent> response) {
        System.out.printf("[%s] router subscribed: %s%n", node.settings().engineId(), request.getSubscriberId());
        events.subscribe(response);
    }
}
