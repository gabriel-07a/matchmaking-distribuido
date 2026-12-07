package br.edu.ifg.matchmaking.engine.server;

import br.edu.ifg.matchmaking.contracts.v1.HeartbeatRequest;
import br.edu.ifg.matchmaking.contracts.v1.PeerAck;
import br.edu.ifg.matchmaking.contracts.v1.PeerServiceGrpc;
import br.edu.ifg.matchmaking.contracts.v1.RemoveTickets;
import br.edu.ifg.matchmaking.contracts.v1.ReplicateRequest;
import br.edu.ifg.matchmaking.engine.domain.Ticket;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.StatusRuntimeException;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Lado da PRIMÁRIA na replicação: copia tudo q acontece no grupo dela pra backup
 * (a próxima engine do anel) e manda o heartbeat
 *
 * o q ela faz:
 *   1 ao subir, manda um snapshot pra backup antes de atender, se a backup recusar é
 *     pq alguém já assumiu o grupo enquanto ela estava fora (época maior), então ela
 *     se rebaixa e não atende nada (é o caso do primário zumbi q voltou)
 *     se a backup não responder em 2 s, assume sozinha (ex: cluster subindo todo junto)
 *   2 cada Enqueue aceito e cada sala formada vira um Replicate, a primária espera a
 *     resposta antes de responder o router (replicação síncrona)
 *   3 a cada 500 ms manda um Heartbeat, se a backup tiver perdido coisa (reiniciou)
 *     ela responde needs_snapshot e a primária manda o grupo inteiro de novo
 *   4 se a backup cair, a primária continua atendendo sozinha (prefere ficar disponível)
 *     e qnd a backup volta ela recebe um snapshot e tudo volta a ficar sincronizado
 *   5 qlqr resposta "recusado" (época velha) rebaixa o grupo na hora
 *
 * tudo aqui roda na thread writer do grupo (o heartbeat é agendado nela e o Replicator
 * é chamado de dentro do call()), por isso os campos não precisam de volatile nem lock
 * e as mensagens saem na mesma ordem q as alterações aconteceram
 */
final class PrimaryReplicator implements ReplicaGroup.Replicator, AutoCloseable {

    private final EngineSettings settings;
    private final ReplicaGroup group;
    private final ManagedChannel channel;
    private final PeerServiceGrpc.PeerServiceBlockingStub stub;

    // true enquanto ainda não confirmou com a backup se pode ser primária
    private boolean starting = true;
    // true qnd a backup tem uma cópia completa, false qnd precisa mandar snapshot
    private boolean inSync = false;
    // pra não encher o log com a mesma mensagem a cada 500 ms
    private boolean backupOffline = false;
    private Instant startedAt;

    PrimaryReplicator(EngineSettings settings, ReplicaGroup group) {
        this.settings = settings;
        this.group = group;
        // o canal é a conexão gRPC com a backup, plaintext pq é dentro do cluster
        this.channel = ManagedChannelBuilder.forTarget(settings.backupAddress()).usePlaintext().build();
        this.stub = PeerServiceGrpc.newBlockingStub(channel);
    }

    // agenda o heartbeat na writer do grupo
    void start() {
        group.every(settings.heartbeatInterval(), this::tick);
    }

    /**
     * cada chamada tem prazo igual ao intervalo do heartbeat, sem prazo uma backup
     * travada deixaria a writer parada esperando e a engine inteira parava de responder
     */
    private PeerServiceGrpc.PeerServiceBlockingStub peer() {
        return stub.withDeadlineAfter(settings.heartbeatInterval().toMillis(), TimeUnit.MILLISECONDS);
    }

    // roda a cada 500 ms
    private void tick() {
        if (startedAt == null) {
            startedAt = Instant.now();
        }
        if (starting) {
            handshake();
            return;
        }
        if (!group.isPrimary()) {
            return; // rebaixado, quem manda agora é outra engine
        }
        try {
            if (inSync) {
                handle(peer().heartbeat(heartbeat()), false);
            } else {
                handle(peer().replicate(snapshotRequest()), true);
            }
        } catch (StatusRuntimeException e) {
            offline(e);
        }
    }

    // passo 1: pergunta pra backup se pode assumir o grupo
    private void handshake() {
        try {
            PeerAck ack = peer().replicate(snapshotRequest());
            starting = false;
            if (!ack.getAccepted()) {
                stepDown(ack);
                return;
            }
            inSync = true;
            group.becomePrimary();
            log("backup %s confirmed, primary of group %d (epoch %d)",
                    settings.backupAddress(), group.groupId(), group.epoch());
        } catch (StatusRuntimeException e) {
            if (Duration.between(startedAt, Instant.now()).compareTo(settings.failoverTimeout()) >= 0) {
                starting = false;
                backupOffline = true;
                group.becomePrimary();
                log("backup %s not responding (%s), primary of group %d without backup",
                        settings.backupAddress(), e.getStatus().getCode(), group.groupId());
            }
        }
    }

    // passo 2: ticket aceito -> backup
    @Override
    public void replicateEnqueue(ReplicaGroup group, int partitionId, Ticket ticket) {
        send(base().setEnqueue(ProtoMapper.replicated(partitionId, ticket)).build());
    }

    // passo 2: tickets q viraram sala -> backup tira eles da cópia
    @Override
    public void replicateRemove(ReplicaGroup group, int partitionId, List<Ticket> tickets) {
        RemoveTickets.Builder remove = RemoveTickets.newBuilder().setPartitionId(partitionId);
        tickets.forEach(ticket -> remove.addTicketIds(ticket.ticketId()));
        send(base().setRemove(remove).build());
    }

    /**
     * se a backup está fora de sincronia nem tenta mandar a alteração solta, o
     * próximo heartbeat manda o snapshot com tudo (inclusive essa alteração)
     */
    private void send(ReplicateRequest request) {
        if (starting || !inSync) {
            return;
        }
        try {
            handle(peer().replicate(request), false);
        } catch (StatusRuntimeException e) {
            offline(e);
        }
    }

    // trata a resposta da backup (passos 3 e 5)
    private void handle(PeerAck ack, boolean wasSnapshot) {
        if (!ack.getAccepted()) {
            stepDown(ack);
            return;
        }
        if (backupOffline) {
            backupOffline = false;
            log("backup %s is back", settings.backupAddress());
        }
        if (wasSnapshot) {
            inSync = true;
            log("backup %s resynced with snapshot of group %d (%d tickets)",
                    settings.backupAddress(), group.groupId(), group.queuedTickets());
        }
        if (ack.getNeedsSnapshot()) {
            inSync = false;
        }
    }

    // passo 4: backup não respondeu, segue sozinha e marca q vai precisar de snapshot
    private void offline(StatusRuntimeException e) {
        inSync = false;
        if (!backupOffline) {
            backupOffline = true;
            log("backup %s unreachable (%s), group %d running without backup",
                    settings.backupAddress(), e.getStatus().getCode(), group.groupId());
        }
        // o gRPC espera cada vez mais entre tentativas de reconectar (até 2 min),
        // isso zera a espera pra perceber logo qnd a backup voltar
        channel.resetConnectBackoff();
    }

    // passo 5: outra engine assumiu com época maior, esse grupo aqui virou zumbi
    private void stepDown(PeerAck ack) {
        log("group %d was taken over by %s (epoch %d > %d), stepping down",
                group.groupId(), ack.getPrimaryEngineId(), ack.getCurrentEpoch(), group.epoch());
        group.demote(ack.getPrimaryEngineId(), ack.getCurrentEpoch());
    }

    // campos q vão em todo Replicate: qual grupo, minha época e quem sou eu
    private ReplicateRequest.Builder base() {
        return ReplicateRequest.newBuilder()
                .setGroupId(group.groupId())
                .setEpoch(group.epoch())
                .setFromEngineId(settings.engineId());
    }

    private ReplicateRequest snapshotRequest() {
        return base().setSnapshot(ProtoMapper.snapshot(group.snapshotAll())).build();
    }

    private HeartbeatRequest heartbeat() {
        return HeartbeatRequest.newBuilder()
                .setGroupId(group.groupId())
                .setEpoch(group.epoch())
                .setFromEngineId(settings.engineId())
                .build();
    }

    private void log(String format, Object... args) {
        System.out.printf("[%s] %s%n", settings.engineId(), String.format(format, args));
    }

    // fecha a conexão com a backup
    @Override
    public void close() {
        channel.shutdownNow();
    }
}
