package br.edu.ifg.matchmaking.engine.server;

import br.edu.ifg.matchmaking.contracts.v1.EnqueueStatus;
import br.edu.ifg.matchmaking.contracts.v1.GroupSnapshot;
import br.edu.ifg.matchmaking.contracts.v1.MatchFound;
import br.edu.ifg.matchmaking.contracts.v1.MatchPlayer;
import br.edu.ifg.matchmaking.contracts.v1.MatchmakingEvent;
import br.edu.ifg.matchmaking.contracts.v1.ReplicatedTicket;
import br.edu.ifg.matchmaking.engine.domain.Ticket;
import br.edu.ifg.matchmaking.engine.matching.ProposedMatch;
import br.edu.ifg.matchmaking.engine.queue.EnqueueOutcome;
import com.google.protobuf.Timestamp;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Tradução entre o domínio da engine e as mensagens do protobuf
 *
 * as classes de domínio (Ticket, PartitionQueue, MatchFinder...) não sabem que
 * o protobuf existe, só essa classe conhece os dois lados, então se o
 * contrato mudar só esse arquivo muda e o domínio continua testável com
 * JUnit puro, sem gRPC (é a ideia de "adaptador" da arquitetura hexagonal)
 */
final class ProtoMapper {

    // prazo do Ready Check que vai no MatchFound (15 s)
    static final Duration READY_CHECK = Duration.ofSeconds(15);

    private ProtoMapper() {
        // classe utilitária: só métodos estáticos, não se instancia
    }

    /**
     * resultado do domínio -> status do contrato
     * o switch sobre um enum sem "default" faz o compilador reclamar se
     * alguém criar um EnqueueOutcome novo e esquecer de tratar aqui
     */
    static EnqueueStatus toProto(EnqueueOutcome outcome) {
        return switch (outcome) {
            case ACCEPTED -> EnqueueStatus.ENQUEUE_STATUS_ACCEPTED;
            case DUPLICATE -> EnqueueStatus.ENQUEUE_STATUS_DUPLICATE;
            case ALREADY_QUEUED -> EnqueueStatus.ENQUEUE_STATUS_ALREADY_QUEUED;
        };
    }

    /**
     * monta o evento MatchFound de uma sala formada
     *
     * @param partitionId partição de onde a sala saiu (o router usa no Vote)
     * @param epoch       época do grupo que formou a sala (o router descarta época antiga)
     * @param match       os 5 tickets da sala
     * @param now         hora da formação (base do prazo do Ready Check)
     */
    static MatchmakingEvent matchFound(int partitionId, long epoch, ProposedMatch match, Instant now) {
        MatchFound.Builder found = MatchFound.newBuilder()
                .setMatchId("m-" + UUID.randomUUID())
                .setReadyCheckDeadline(timestamp(now.plus(READY_CHECK)));
        for (Ticket ticket : match.tickets()) {
            found.addPlayers(MatchPlayer.newBuilder()
                    .setPlayerId(ticket.playerId())
                    .setMmr(ticket.mmr()));
        }
        return MatchmakingEvent.newBuilder()
                // event_id único: se o mesmo evento chegar duas vezes, o router descarta a repetição
                .setEventId(UUID.randomUUID().toString())
                .setPartitionId(partitionId)
                .setEpoch(epoch)
                .setOccurredAt(timestamp(now))
                .setMatchFound(found) // o "oneof payload": este evento é do tipo MatchFound
                .build();
    }

    // Instant do Java -> google.protobuf.Timestamp (segundos + nanossegundos)
    static Timestamp timestamp(Instant instant) {
        return Timestamp.newBuilder()
                .setSeconds(instant.getEpochSecond())
                .setNanos(instant.getNano())
                .build();
    }

    // google.protobuf.Timestamp -> Instant, o caminho de volta do timestamp()
    static Instant instant(Timestamp timestamp) {
        return Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos());
    }

    // ------------------------------------------------------- replicação (peer.proto)

    // ticket da fila -> ticket q vai pra backup, leva a hora de entrada original junto
    static ReplicatedTicket replicated(int partitionId, Ticket ticket) {
        return ReplicatedTicket.newBuilder()
                .setPartitionId(partitionId)
                .setTicketId(ticket.ticketId())
                .setPlayerId(ticket.playerId())
                .setMmr(ticket.mmr())
                .setEnqueuedAt(timestamp(ticket.enqueuedAt()))
                .build();
    }

    // ticket q chegou da primária -> ticket da fila da backup
    static Ticket ticket(ReplicatedTicket replicated) {
        return new Ticket(replicated.getTicketId(), replicated.getPlayerId(),
                replicated.getMmr(), instant(replicated.getEnqueuedAt()));
    }

    // o grupo inteiro (partição -> tickets) -> mensagem de snapshot
    static GroupSnapshot snapshot(Map<Integer, List<Ticket>> tickets) {
        GroupSnapshot.Builder snapshot = GroupSnapshot.newBuilder();
        tickets.forEach((partition, list) -> list.forEach(ticket -> snapshot.addTickets(replicated(partition, ticket))));
        return snapshot.build();
    }

    // mensagem de snapshot -> partição -> tickets, pra backup trocar a cópia dela
    static Map<Integer, List<Ticket>> tickets(GroupSnapshot snapshot) {
        Map<Integer, List<Ticket>> result = new TreeMap<>();
        for (ReplicatedTicket replicated : snapshot.getTicketsList()) {
            result.computeIfAbsent(replicated.getPartitionId(), p -> new ArrayList<>()).add(ticket(replicated));
        }
        return result;
    }
}
