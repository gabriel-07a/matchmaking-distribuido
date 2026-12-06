package br.edu.ifg.matchmaking.engine.server;

import br.edu.ifg.matchmaking.engine.domain.MatchmakingConfig;
import br.edu.ifg.matchmaking.engine.domain.Ticket;
import br.edu.ifg.matchmaking.engine.matching.MatchFinder;
import br.edu.ifg.matchmaking.engine.matching.ProposedMatch;
import br.edu.ifg.matchmaking.engine.queue.EnqueueOutcome;
import br.edu.ifg.matchmaking.engine.queue.PartitionQueue;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Grupo de replicação: o conjunto de filas que UM primário atende
 *
 * a unidade que vai ser replicada não é uma fila solta, é tudo o que uma engine
 * atende como primária, a engine-i é primária do grupo i e a próxima engine do
 * anel (i+1) guarda uma CÓPIA deste grupo como backup, e assume no lugar dela se ela cair
 * a mesma classe serve pros dois lados, o q muda é o "primary":
 *   primária: aceita Enqueue, pareia e manda cada alteração pro Replicator
 *   backup: não pareia, só aplica as alterações q chegam da primária (apply...)
 *
 * uma fila por partição
 * dentro do grupo tem uma {@link PartitionQueue} por partição, normalmente só existe
 * a partição "de casa" (mesmo número do grupo), mas o balanceador do router pode
 * mandar pra cá jogadores de OUTRA partição qnd a engine de casa deles está
 * cheia (transbordo), esses jogadores ficam numa fila separada, criada sob demanda,
 * é a "fila lógica", como cada fila é ordenada por MMR e o pareamento
 * só junta tickets próximos, jogadores de faixas diferentes nunca se misturam
 *
 * toda alteração das filas roda numa thread exclusiva do grupo, a "writer",
 * o gRPC atende cada chamada numa thread diferente e em vez de usar locks
 * essas threads entregam o trabalho para a writer com {@link #call} e esperam
 * a varredura de pareamento, o heartbeat e a replicação tbm rodam na writer, então
 * nunca acontece de um Enqueue mexer na fila no meio de uma varredura e as
 * alterações chegam na backup na mesma ordem q aconteceram aqui
 */
public final class ReplicaGroup implements AutoCloseable {

    /**
     * quem quer ser avisado qnd uma sala é formada, na prática é a EngineNode,
     * que transforma a sala num evento MatchFound e manda para os routers
     */
    public interface MatchListener {
        void onMatch(ReplicaGroup group, int partitionId, ProposedMatch match);
    }

    /**
     * Quem copia as alterações da primária pra backup (o PrimaryReplicator)
     * é chamado na writer, dps da alteração local e ANTES de responder o router,
     * por isso o ack pro router só sai qnd a backup já tem o ticket
     */
    public interface Replicator {
        // sem replicação (cluster de 1 engine ou grupo de backup)
        Replicator NONE = new Replicator() {
            @Override public void replicateEnqueue(ReplicaGroup group, int partitionId, Ticket ticket) { }
            @Override public void replicateRemove(ReplicaGroup group, int partitionId, List<Ticket> tickets) { }
        };

        void replicateEnqueue(ReplicaGroup group, int partitionId, Ticket ticket);

        void replicateRemove(ReplicaGroup group, int partitionId, List<Ticket> tickets);
    }

    /**
     * Lançada qnd chega um Enqueue num grupo q não é primário aqui
     * (ainda está subindo ou foi rebaixado pq outra engine assumiu)
     * o MatchmakingServiceImpl transforma isso no status NOT_PRIMARY pro router
     */
    public static final class NotPrimaryException extends RuntimeException {
        private final String primaryEngineId;

        NotPrimaryException(int groupId, String primaryEngineId) {
            super("group " + groupId + " is not primary here");
            this.primaryEngineId = primaryEngineId;
        }

        // quem é o primário agora, "" se não souber
        public String primaryEngineId() {
            return primaryEngineId;
        }
    }

    // número do grupo, igual ao número da engine primária original (engine-N -> grupo N)
    private final int groupId;

    /**
     * partição -> fila daquela partição
     * ConcurrentHashMap porque o GetLoad lê o tamanho das filas de outra thread,
     * enquanto a writer pode estar criando uma fila nova
     */
    private final Map<Integer, PartitionQueue> queues = new ConcurrentHashMap<>();

    // algoritmo de pareamento (janela deslizante de 5)
    private final MatchFinder finder;

    // avisado a cada sala formada
    private final MatchListener listener;

    /**
     * a thread "writer": um executor com UMA thread só, que tbm sabe
     * agendar tarefas periódicas (a varredura e o heartbeat a cada 500 ms)
     */
    private final ScheduledExecutorService writer;

    /**
     * true = esse grupo é primário aqui (pareia e responde aos routers)
     * false = é só uma cópia de backup (não pareia)
     * volatile pq é escrito pela writer e lido por outras threads (GetLoad),
     * então toda thread precisa enxergar o valor mais recente
     */
    private volatile boolean primary;

    /**
     * época (número de mandato) do grupo, sobe a cada failover
     * Vai em todos os eventos e em toda mensagem pra backup, qm tem a época menor
     * é um primário zumbi e é ignorado
     */
    private volatile long epoch;

    // começa sem replicação, a EngineNode liga o PrimaryReplicator no grupo dela
    private volatile Replicator replicator = Replicator.NONE;

    // qnd o grupo é rebaixado guarda quem assumiu, pra mandar no NOT_PRIMARY
    private volatile String primaryHint = "";

    public ReplicaGroup(int groupId, boolean primary, long epoch,
                        MatchmakingConfig config, MatchListener listener) {
        this.groupId = groupId;
        this.primary = primary;
        this.epoch = epoch;
        this.finder = new MatchFinder(config);
        this.listener = listener;
        // dá nome à thread ("group-0", "group-1"...) pra aparecer nos logs
        this.writer = Executors.newSingleThreadScheduledExecutor(r -> new Thread(r, "group-" + groupId));
    }

    // liga a replicação desse grupo (só no grupo primário da engine)
    public void setReplicator(Replicator replicator) {
        this.replicator = replicator;
    }

    // liga a varredura periódica de pareamento
    public void startMatching(Duration interval) {
        every(interval, () -> scan(Instant.now()));
    }

    /**
     * Agenda uma tarefa repetida na writer (varredura, heartbeat, detector de falha)
     * scheduleWithFixedDelay espera o intervalo DEPOIS de cada execução terminar,
     * então uma execução lenta nunca se sobrepõe à seguinte
     *
     * Tem o try/catch pq se uma tarefa agendada lança exceção, o
     * ScheduledExecutorService CANCELA as próximas execuções em silêncio,
     * sem ele um único bug pararia o pareamento ou o heartbeat para sempre
     */
    public void every(Duration interval, Runnable task) {
        long ms = interval.toMillis();
        writer.scheduleWithFixedDelay(() -> {
            try {
                task.run();
            } catch (RuntimeException e) {
                System.err.println("[group-" + groupId + "] periodic task failed: " + e);
            }
        }, ms, ms, TimeUnit.MILLISECONDS);
    }

    /**
     * executa a tarefa na thread writer e espera o resultado, é assim que as
     * threads do gRPC alteram a fila sem precisar de lock
     * se a tarefa lançar uma exceção ela é relançada aqui, na thread de quem chamou
     */
    public <T> T call(Callable<T> task) {
        try {
            return writer.submit(task).get();
        } catch (InterruptedException e) {
            // restaura a flag de interrupção antes de seguir (boa prática)
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", e);
        } catch (ExecutionException e) {
            // a exceção original vem "embrulhada" em ExecutionException, então desembrulha
            if (e.getCause() instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new IllegalStateException(e.getCause());
        }
    }

    /**
     * Coloca o ticket na fila da partição (lado da primária)
     *   1 se o grupo não é primário aqui, recusa (NOT_PRIMARY)
     *   2 coloca na fila local
     *   3 se entrou, copia pra backup e só dps disso devolve o resultado
     *   4 se no meio da cópia a backup disse q outra engine já assumiu (época maior),
     *     desfaz e recusa, pq esse grupo virou zumbi
     */
    public EnqueueOutcome enqueue(int partitionId, Ticket ticket) {
        return call(() -> {
            if (!primary) {
                throw new NotPrimaryException(groupId, primaryHint);
            }
            EnqueueOutcome outcome = queue(partitionId).enqueue(ticket);
            if (outcome == EnqueueOutcome.ACCEPTED) {
                replicator.replicateEnqueue(this, partitionId, ticket);
                if (!primary) {
                    queue(partitionId).remove(ticket.ticketId());
                    throw new NotPrimaryException(groupId, primaryHint);
                }
            }
            return outcome;
        });
    }

    // fila da partição, cria na primeira vez que a partição aparece (fila lógica)
    private PartitionQueue queue(int partitionId) {
        return queues.computeIfAbsent(partitionId, PartitionQueue::new);
    }

    // ---------------------------------------------------------------------------------
    // lado da backup e troca de papel, esses métodos SÓ podem ser chamados de dentro da
    // writer (dentro de um call() ou de uma tarefa do every()), por isso não são públicos
    // ---------------------------------------------------------------------------------

    // aplica um Enqueue q veio da primária, se for repetido a fila responde DUPLICATE e nada muda
    void applyEnqueue(int partitionId, Ticket ticket) {
        queue(partitionId).enqueue(ticket);
    }

    // aplica a saída dos tickets q viraram sala na primária
    void applyRemove(int partitionId, Collection<String> ticketIds) {
        PartitionQueue queue = queues.get(partitionId);
        if (queue != null) {
            ticketIds.forEach(queue::remove);
        }
    }

    // troca a cópia inteira pelo snapshot q a primária mandou
    void replaceAll(Map<Integer, List<Ticket>> tickets) {
        queues.clear();
        tickets.forEach((partition, list) -> list.forEach(ticket -> queue(partition).enqueue(ticket)));
    }

    // todos os tickets do grupo separados por partição, é o q vai no snapshot
    Map<Integer, List<Ticket>> snapshotAll() {
        Map<Integer, List<Ticket>> result = new TreeMap<>();
        queues.forEach((partition, queue) -> result.put(partition, new ArrayList<>(queue.snapshot())));
        return result;
    }

    // a backup assume: nova época, e a partir da próxima varredura já pareia
    void promote() {
        epoch = epoch + 1;
        primary = true;
        primaryHint = "";
    }

    // a primária confirmou q ninguém assumiu o lugar dela e começa a atender
    void becomePrimary() {
        primary = true;
        primaryHint = "";
    }

    /**
     * outra engine assumiu esse grupo com uma época maior, então esse aqui é um zumbi
     * para de atender e apaga as filas, quem tem os tickets válidos é a nova primária
     */
    void demote(String newPrimaryEngineId, long newEpoch) {
        primary = false;
        primaryHint = newPrimaryEngineId;
        epoch = Math.max(epoch, newEpoch);
        queues.clear();
    }

    // a backup passa a conhecer a época atual da primária
    void setEpoch(long epoch) {
        this.epoch = epoch;
    }

    /**
     * uma varredura de pareamento (roda na writer)
     * pra cada fila pede ao MatchFinder as salas possíveis, tira os tickets
     * dessas salas da fila, copia essa saída pra backup e só dps avisa o listener
     *
     * a ordem importa: se publicasse a sala antes de replicar e a engine caísse bem
     * no meio, a backup ainda teria esses 5 jogadores e formaria a sala de novo
     */
    void scan(Instant now) {
        if (!primary) {
            return; // backup só guarda a cópia; quem pareia é o primário
        }
        for (PartitionQueue queue : queues.values()) {
            for (ProposedMatch match : finder.findMatches(queue.snapshot(), now)) {
                queue.removeAll(match.tickets());
                replicator.replicateRemove(this, queue.partitionId(), match.tickets());
                if (!primary) {
                    return; // foi rebaixado no meio da replicação, zumbi não publica sala
                }
                listener.onMatch(this, queue.partitionId(), match);
            }
        }
    }

    // total de tickets esperando somando todas as filas do grupo, é a "carga" do GetLoad
    public int queuedTickets() {
        int total = 0;
        for (PartitionQueue queue : queues.values()) {
            total += queue.size();
        }
        return total;
    }

    // partição -> quantos tickets na fila, TreeMap pra sair em ordem de partição
    public Map<Integer, Integer> queuedByPartition() {
        Map<Integer, Integer> result = new TreeMap<>();
        queues.forEach((partition, queue) -> result.put(partition, queue.size()));
        return result;
    }

    public int groupId() {
        return groupId;
    }

    public boolean isPrimary() {
        return primary;
    }

    public long epoch() {
        return epoch;
    }

    // para a thread writer (chamado no desligamento da engine)
    @Override
    public void close() {
        writer.shutdownNow();
    }
}
