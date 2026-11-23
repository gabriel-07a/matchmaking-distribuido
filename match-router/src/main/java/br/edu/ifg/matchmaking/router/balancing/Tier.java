package br.edu.ifg.matchmaking.router.balancing;

public enum Tier {
    PRATA(0,1199),
    OURO(1200,1799),
    DIAMANTE(1800,Integer.MAX_VALUE);

    private final int minimo;
    private final int maximo;

    Tier(int minimo, int maximo) {
        this.minimo = minimo;
        this.maximo = maximo;
    }

    public int minimo() {
        return minimo;
    }

    public int maximo() {
        return maximo;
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
