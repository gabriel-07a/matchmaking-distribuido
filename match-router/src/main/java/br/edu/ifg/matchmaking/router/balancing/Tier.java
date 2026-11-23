package br.edu.ifg.matchmaking.router.balancing;

public enum Tier {
    PRATA(0, 1199, "engine-0"),
    OURO(1200, 1799, "engine-1"),
    DIAMANTE(1800, Integer.MAX_VALUE, "engine-2");

    private final int minimo;
    private final int maximo;
    private final String enginePrimario;

    Tier(int minimo, int maximo, String enginePrimario) {
        this.minimo = minimo;
        this.maximo = maximo;
        this.enginePrimario = enginePrimario;
    }

    public int minimo() {
        return minimo;
    }

    public int maximo() {
        return maximo;
    }

    public String enginePrimario() {
        return enginePrimario;
    }

    public static Tier doMmr(int mmr) {
        for (Tier tier : values()) {
            if (mmr >= tier.minimo && mmr <= tier.maximo) {
                return tier;
            }
        }
        throw new IllegalArgumentException("MMR fora das faixas: " + mmr);
    }
}