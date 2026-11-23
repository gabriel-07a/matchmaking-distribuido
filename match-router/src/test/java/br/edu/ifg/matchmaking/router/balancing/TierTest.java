package br.edu.ifg.matchmaking.router.balancing;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class TierTest {

    @Test
    void bordasDePrata() {
        assertEquals(Tier.PRATA, Tier.doMmr(0));
        assertEquals(Tier.PRATA, Tier.doMmr(1199));
    }

    @Test
    void bordasDeOuro() {
        assertEquals(Tier.OURO, Tier.doMmr(1200));
        assertEquals(Tier.OURO, Tier.doMmr(1799));
    }

    @Test
    void bordasDeDiamante() {
        assertEquals(Tier.DIAMANTE, Tier.doMmr(1800));
        assertEquals(Tier.DIAMANTE, Tier.doMmr(5000));
    }

    @Test
    void mmrNegativoLancaErro() {
        assertThrows(IllegalArgumentException.class, () -> Tier.doMmr(-1));
    }
}