package br.edu.ifg.matchmaking.router.balancing;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Ultima carga conhecida de cada engine. Uma entrada que nao e atualizada
 * dentro do prazo e tratada como engine suspeito e sai da copia usada pelo
 * balanceamento (deteccao de falha por timeout).
 */
public class RegistroCargas {

    public static final Duration PRAZO_SUSPEITO = Duration.ofSeconds(2);

    private record Leitura(double score, Instant quando) {
    }

    private final Map<String, Leitura> cargas = new ConcurrentHashMap<>();

    public void atualizar(String engineId, double score) {
        cargas.put(engineId, new Leitura(score, Instant.now()));
    }

    /** Cargas apenas dos engines que responderam dentro do prazo. */
    public Map<String, Double> copia() {
        Instant agora = Instant.now();
        Map<String, Double> vivos = new TreeMap<>();
        for (Map.Entry<String, Leitura> e : cargas.entrySet()) {
            if (Duration.between(e.getValue().quando(), agora).compareTo(PRAZO_SUSPEITO) <= 0) {
                vivos.put(e.getKey(), e.getValue().score());
            }
        }
        return vivos;
    }

    /** Engines que deixaram de responder dentro do prazo. */
    public Map<String, Double> suspeitos() {
        Instant agora = Instant.now();
        Map<String, Double> suspeitos = new TreeMap<>();
        for (Map.Entry<String, Leitura> e : cargas.entrySet()) {
            if (Duration.between(e.getValue().quando(), agora).compareTo(PRAZO_SUSPEITO) > 0) {
                suspeitos.put(e.getKey(), e.getValue().score());
            }
        }
        return suspeitos;
    }

    public void imprimirAnalise() {
        Map<String, Double> vivos = copia();
        for (String id : suspeitos().keySet()) {
            System.out.println("engine suspeito (sem resposta em 2 s): " + id);
        }
        if (vivos.isEmpty()) {
            return;
        }
        double media = BoundedLoadBuckets.media(vivos);
        System.out.printf("analise carga media=%.1f limiteDividir=%.1f%n",
                media, BoundedLoadBuckets.LIMITE_DIVIDIR * media);
        for (Map.Entry<String, Double> e : vivos.entrySet()) {
            double carga = e.getValue();
            String estado = BoundedLoadBuckets.deveDividir(carga, media) ? "CHEIO"
                    : BoundedLoadBuckets.deveJuntar(carga, media) ? "LEVE"
                    : "NORMAL";
            System.out.printf("  %s score=%.1f %s%n", e.getKey(), carga, estado);
        }
    }
}