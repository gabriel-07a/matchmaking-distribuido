package br.edu.ifg.matchmaking.router.engine;

import br.edu.ifg.matchmaking.contracts.v1.GetLoadRequest;
import br.edu.ifg.matchmaking.contracts.v1.LoadReport;
import br.edu.ifg.matchmaking.contracts.v1.MatchmakingServiceGrpc;
import io.grpc.ManagedChannel;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class PollerCarga implements AutoCloseable {

    private final MatchmakingServiceGrpc.MatchmakingServiceBlockingStub stub;
    private final ScheduledExecutorService agendador = Executors.newSingleThreadScheduledExecutor();

    public PollerCarga(ManagedChannel canal) {
        this.stub = MatchmakingServiceGrpc.newBlockingStub(canal);
    }

    public void iniciar() {
        agendador.scheduleAtFixedRate(this::consultar, 0, 500, TimeUnit.MILLISECONDS);
    }

    private void consultar() {
        try {
            LoadReport relatorio = stub.withDeadlineAfter(2, TimeUnit.SECONDS)
                    .getLoad(GetLoadRequest.newBuilder().build());

            System.out.println("carga " + relatorio.getEngineId()
                    + " score=" + relatorio.getLoadScore()
                    + " partições=" + relatorio.getPartitionsCount());
        } catch (Exception e) {
            System.out.println("falha ao consultar carga: " + e.getMessage());
        }
    }

    @Override
    public void close() {
        agendador.shutdownNow();
    }
}