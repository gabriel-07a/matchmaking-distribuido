package br.edu.ifg.matchmaking.router.balancing;

import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

public class RegistroCargas {

    private final Map<String, Double> cargas = new ConcurrentHashMap<>();

    public void atualizar(String engineId, double score) {
        cargas.put(engineId, score);
    }

    public Map<String, Double> copia() {
        return new TreeMap<>(cargas);
    }
    

    public void imprimirAnalise() {
        Map<String, Double> copia = new TreeMap<>(cargas);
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
