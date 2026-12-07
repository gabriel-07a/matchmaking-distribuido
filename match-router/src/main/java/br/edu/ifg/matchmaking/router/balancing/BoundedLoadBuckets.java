package br.edu.ifg.matchmaking.router.balancing;

import java.util.HashMap;
import java.util.Map;

/**
 * Regras do Bounded-Load Buckets. Sem I/O e sem estado: mesma entrada,
 * mesma saída, em qualquer réplica do router.
 */
public final class BoundedLoadBuckets {

    public static final double LIMITE_DIVIDIR = 1.25;
    public static final double LIMITE_JUNTAR = 0.8;
    // abaixo disso não vale desviar: com poucos jogadores na fila o desvio só espalha a
    // faixa entre engines e impede de juntar 5 numa sala (10 = duas salas)
    public static final double CARGA_MINIMA = 10.0;

    private BoundedLoadBuckets() {
    }

    public static double media(Map<String, Double> cargas) {
        if (cargas.isEmpty()) {
            return 0.0;
        }
        double soma = 0.0;
        for (double carga : cargas.values()) {
            soma += carga;
        }
        return soma / cargas.size();
    }

    public static boolean deveDividir(double carga, double media) {
        return media > 0 && carga >= CARGA_MINIMA && carga > LIMITE_DIVIDIR * media;
    }

    public static boolean deveJuntar(double carga, double media) {
        return media > 0 && carga < LIMITE_JUNTAR * media;
    }

    /**
     * Engine com menor carga. Empate é resolvido pelo id, para que as duas
     * réplicas escolham sempre o mesmo.
     */
    public static String menosCarregado(Map<String, Double> cargas) {
        return cargas.entrySet().stream()
                .min(Map.Entry.<String, Double>comparingByValue()
                        .thenComparing(Map.Entry.comparingByKey()))
                .map(Map.Entry::getKey)
                .orElseThrow(() -> new IllegalArgumentException("nenhum engine disponível"));
    }

    /**
     * Engine que deve receber um novo jogador da faixa cujo primário é {@code original}.
     *
     * Só transborda se o original estiver cheio. O destino precisa existir,
     * não estar cheio e ter carga estritamente menor que a do original.
     * Em qualquer outro caso, devolve o original.
     */
    public static String escolherEngine(String original, Map<String, Double> cargas) {
        Double cargaOriginal = cargas.get(original);
        if (cargaOriginal == null) {
            return original;
        }

        double media = media(cargas);
        if (!deveDividir(cargaOriginal, media)) {
            return original;
        }

        Map<String, Double> outros = new HashMap<>(cargas);
        outros.remove(original);
        if (outros.isEmpty()) {
            return original;
        }

        String candidato = menosCarregado(outros);
        double cargaCandidato = outros.get(candidato);
        if (deveDividir(cargaCandidato, media) || cargaCandidato >= cargaOriginal) {
            return original;
        }
        return candidato;
    }
}