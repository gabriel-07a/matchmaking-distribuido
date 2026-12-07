package br.edu.ifg.matchmaking.engine.server;

import br.edu.ifg.matchmaking.contracts.v1.HeartbeatRequest;
import br.edu.ifg.matchmaking.contracts.v1.PeerAck;
import br.edu.ifg.matchmaking.contracts.v1.PeerServiceGrpc;
import br.edu.ifg.matchmaking.contracts.v1.ReplicateRequest;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;

/**
 * Implementação do PeerService (peer.proto), o contrato engine <-> engine
 * é só a porta de entrada, quem decide se aceita ou recusa é a BackupReplica
 * roda na mesma porta do MatchmakingService, o servidor gRPC atende os dois
 */
final class PeerServiceImpl extends PeerServiceGrpc.PeerServiceImplBase {

    // null qnd o cluster tem 1 engine só (sem replicação)
    private final BackupReplica backup;

    PeerServiceImpl(EngineNode node) {
        this.backup = node.backup();
    }

    @Override
    public void replicate(ReplicateRequest request, StreamObserver<PeerAck> response) {
        if (!guardsGroup(request.getGroupId(), response)) {
            return;
        }
        response.onNext(backup.onReplicate(request));
        response.onCompleted();
    }

    @Override
    public void heartbeat(HeartbeatRequest request, StreamObserver<PeerAck> response) {
        if (!guardsGroup(request.getGroupId(), response)) {
            return;
        }
        response.onNext(backup.onHeartbeat(request));
        response.onCompleted();
    }

    /**
     * confere se essa engine é mesmo a backup desse grupo, se não for é erro de
     * configuração (BACKUP_ADDRESS apontando pra engine errada), então vai como
     * código de erro do gRPC e não como resposta normal
     */
    private boolean guardsGroup(int groupId, StreamObserver<PeerAck> response) {
        if (backup != null && backup.group().groupId() == groupId) {
            return true;
        }
        response.onError(Status.FAILED_PRECONDITION
                .withDescription("this engine is not the backup of group " + groupId)
                .asRuntimeException());
        return false;
    }
}
