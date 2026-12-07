package br.edu.ifg.matchmaking.engine.server;

import br.edu.ifg.matchmaking.contracts.v1.HeartbeatRequest;
import br.edu.ifg.matchmaking.contracts.v1.PeerAck;
import br.edu.ifg.matchmaking.contracts.v1.ReplicateRequest;
import br.edu.ifg.matchmaking.engine.domain.MatchmakingConfig;

import java.time.Duration;
import java.time.Instant;

/**
 * Lado da BACKUP na replicação: a cópia do grupo da engine anterior do anel
 * (a engine-1 guarda a cópia do grupo 0, a engine-2 do grupo 1 e a engine-0 do grupo 2)
 *
 * o q ela faz:
 *   1 aplica na cópia cada Replicate q chega da primária (enqueue, remove ou snapshot)
 *   2 guarda a hora da última mensagem da primária, qlqr Replicate ou Heartbeat conta
 *   3 detector de falha: a cada 500 ms olha qnt tempo faz q a primária não fala nada,
 *     se passou de 2 s considera q ela caiu e se promove: época + 1 e começa a parear
 *     (os tickets já estão aqui, então os jogadores não perdem o lugar na fila)
 *   4 fencing: recusa qlqr mensagem com época menor q a dela, assim um primário antigo
 *     q volta (ou q só ficou sem rede) descobre q foi substituído e se rebaixa
 *
 * só promove se já ouviu a primária pelo menos uma vez, senão no começo do cluster,
 * qnd a backup sobe antes da primária, ela assumiria um grupo vazio à toa
 *
 * igual o PrimaryReplicator, tudo roda na writer do grupo de backup (as mensagens
 * entram com group.call() e o detector é agendado com group.every())
 */
final class BackupReplica implements AutoCloseable {

    private final EngineSettings settings;
    private final ReplicaGroup group;

    // true qnd a cópia está completa (já recebeu um snapshot nessa época)
    private boolean synced = false;
    // última vez q a primária falou alguma coisa, null = nunca falou
    private Instant lastHeard;

    BackupReplica(EngineSettings settings, MatchmakingConfig config, ReplicaGroup.MatchListener listener) {
        this.settings = settings;
        // começa como backup (primary = false) e época 0, a primeira mensagem já traz a época real
        this.group = new ReplicaGroup(settings.backedUpGroup(), false, 0, config, listener);
    }

    // liga a varredura (só pareia dps de promovido) e o detector de falha
    void start() {
        group.startMatching(settings.scanInterval());
        group.every(settings.heartbeatInterval(), this::checkPrimary);
    }

    // passo 1: chegou uma alteração da primária
    PeerAck onReplicate(ReplicateRequest request) {
        return group.call(() -> {
            PeerAck rejected = fence(request.getEpoch());
            if (rejected != null) {
                return rejected;
            }
            heard(request.getEpoch());
            switch (request.getOpCase()) {
                case ENQUEUE -> group.applyEnqueue(request.getEnqueue().getPartitionId(),
                        ProtoMapper.ticket(request.getEnqueue()));
                case REMOVE -> group.applyRemove(request.getRemove().getPartitionId(),
                        request.getRemove().getTicketIdsList());
                case SNAPSHOT -> {
                    group.replaceAll(ProtoMapper.tickets(request.getSnapshot()));
                    synced = true;
                }
                case OP_NOT_SET -> { }
            }
            return accepted();
        });
    }

    // passo 2: chegou um heartbeat, só marca q a primária está viva
    PeerAck onHeartbeat(HeartbeatRequest request) {
        return group.call(() -> {
            PeerAck rejected = fence(request.getEpoch());
            if (rejected != null) {
                return rejected;
            }
            heard(request.getEpoch());
            return accepted();
        });
    }

    /**
     * passo 4: devolve a recusa se a época de quem mandou é velha, ou null se pode aceitar
     * se esse grupo já foi promovido aqui, até a mesma época é recusada, pq aí quem
     * manda é essa engine e não a q está mandando a mensagem
     */
    private PeerAck fence(long senderEpoch) {
        boolean stale = senderEpoch < group.epoch() || (group.isPrimary() && senderEpoch <= group.epoch());
        if (!stale) {
            return null;
        }
        return PeerAck.newBuilder()
                .setAccepted(false)
                .setCurrentEpoch(group.epoch())
                .setPrimaryEngineId(group.isPrimary() ? settings.engineId() : "")
                .build();
    }

    // anota q a primária falou, se a época subiu a cópia pode estar velha e precisa de snapshot
    private void heard(long senderEpoch) {
        if (senderEpoch > group.epoch()) {
            group.setEpoch(senderEpoch);
            synced = false;
        }
        lastHeard = Instant.now();
    }

    private PeerAck accepted() {
        return PeerAck.newBuilder()
                .setAccepted(true)
                .setCurrentEpoch(group.epoch())
                .setNeedsSnapshot(!synced)
                .build();
    }

    // passo 3: detector de falha, roda a cada 500 ms
    private void checkPrimary() {
        if (group.isPrimary() || lastHeard == null) {
            return;
        }
        Duration silence = Duration.between(lastHeard, Instant.now());
        if (silence.compareTo(settings.failoverTimeout()) < 0) {
            return;
        }
        group.promote();
        System.out.printf("[%s] no heartbeat from %s for %d ms, taking over group %d with epoch %d (%d tickets kept)%n",
                settings.engineId(), EngineSettings.engineName(group.groupId()), silence.toMillis(),
                group.groupId(), group.epoch(), group.queuedTickets());
    }

    ReplicaGroup group() {
        return group;
    }

    @Override
    public void close() {
        group.close();
    }
}
