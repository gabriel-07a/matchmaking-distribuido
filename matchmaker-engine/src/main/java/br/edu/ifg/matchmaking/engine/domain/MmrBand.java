package br.edu.ifg.matchmaking.engine.domain;

// MMR é matchmaking rating
/**
 * Faixas fixas de MMR. Cada faixa começa com um engine primário (ADR-0004).
 * O balanceador pode depois dividir uma faixa entre engines (ADR-0003),
 * então "faixa" é a divisão inicial, não necessariamente o dono atual.
 */
public enum MmrBand {
    //constantes do enum
    PRATA(0, 999),
    OURO(1000, 1999),
    DIAMANTE(2000, Integer.MAX_VALUE);

    private final int minMmr;
    private final int maxMmr;
    //construtor do enum, que é automáticamente chamado pelo java na inicialização
    MmrBand(int minMmr, int maxMmr){
        this.maxMmr = maxMmr;
        this.minMmr = minMmr;
    }
    // esse metodo recebe um mmr e devolve a 'patente'(banda) correspondente
    public static MmrBand of(int mmr){
        if(mmr < 0){
            throw new IllegalArgumentException("MMR cannot be negative: " + mmr);
        }
        for (MmrBand band : values()){
            if(mmr <= band.maxMmr){
                return band;
            }
        }
        //é lançado esse erro pq é um ponto que não é alcançavel, se chegar aqui é pq alguém mexeu no limite do diamante
        throw new AssertionError("unreachable: DIAMANTE covers up to Integer.MAX_VALUE");
    }
    //testa se um rank pertence a uma faixa em específico
    // a diferença dele por of é que ele já tem uma faixe e pergunta se o número cabe dentro dela, já o of recebe um número e descobrre em qual ele pertence
    public boolean contains(int mmr){
        return mmr >= minMmr && mmr <= maxMmr;
    }
    public int minMmr(){
        return minMmr;
    }
    public int maxMmr(){
        return maxMmr;
    }

}
