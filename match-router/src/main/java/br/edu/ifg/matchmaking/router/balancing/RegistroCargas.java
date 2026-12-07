package br.edu.ifg.matchmaking.router.balancing;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

public class RegistroCargas {

    // engine sem GetLoad respondido nesse prazo é considerado fora e sai do balanceamento
    public static final Duration PRAZO = Duration.ofSeconds(2);

    private record Leitura(double score, Instant quando) {
    }

    private final Map<String, Leitura> cargas = new ConcurrentHashMap<>();

    // partição -> engine que é PRIMÁRIA dela agora, e a época desse primário
    private final Map<Integer, String> primarios = new ConcurrentHashMap<>();
    private final Map<Integer, Long> epocas = new ConcurrentHashMap<>();

    public void atualizar(String engineId, double score) {
        cargas.put(engineId, new Leitura(score, Instant.now()));
    }

    // registra que o engine é primário da partição; só aceita época igual ou maior
    public void registrarPrimario(int particao, String engineId, long epoca) {
        Long atual = epocas.get(particao);
        if (atual == null || epoca >= atual) {
            primarios.put(particao, engineId);
            epocas.put(particao, epoca);
        }
    }

    public String primarioDe(int particao, String padrao) {
        return primarios.getOrDefault(particao, padrao);
    }

    // só as engines q responderam o GetLoad dentro do prazo
    public Map<String, Double> copia() {
        Instant agora = Instant.now();
        Map<String, Double> vivos = new TreeMap<>();
        cargas.forEach((id, leitura) -> {
            if (Duration.between(leitura.quando(), agora).compareTo(PRAZO) <= 0) {
                vivos.put(id, leitura.score());
            }
        });
        return vivos;
    }

    public void imprimirAnalise() {
        Map<String, Double> copia = copia();
        if (copia.isEmpty()) {
            return;
        }
        double media = BoundedLoadBuckets.media(copia);
        System.out.printf("analise carga media=%.1f limiteDividir=%.1f%n",
                media, BoundedLoadBuckets.LIMITE_DIVIDIR * media);
        for (Map.Entry<String, Double> e : copia.entrySet()) {
            double carga = e.getValue();
            String estado = BoundedLoadBuckets.deveDividir(carga, media) ? "CHEIO"
                    : BoundedLoadBuckets.deveJuntar(carga, media) ? "LEVE"
                    : "NORMAL";
            System.out.printf("  %s score=%.1f %s%n", e.getKey(), carga, estado);
        }
    }
}