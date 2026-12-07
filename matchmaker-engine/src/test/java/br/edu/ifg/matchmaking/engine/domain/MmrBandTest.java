package br.edu.ifg.matchmaking.engine.domain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;


public class MmrBandTest {

    @Test
    void bordersBelongToTheRightBand(){
        assertEquals(MmrBand.PRATA, MmrBand.of(0));
        assertEquals(MmrBand.PRATA, MmrBand.of(999));
        assertEquals(MmrBand.OURO, MmrBand.of(1000));
        assertEquals(MmrBand.OURO, MmrBand.of(1999));
        assertEquals(MmrBand.DIAMANTE, MmrBand.of(2000));
        assertEquals(MmrBand.DIAMANTE, MmrBand.of(10000));
    }

    @Test
    void negativeMmrIsRejected(){
        assertThrows(IllegalArgumentException.class, () -> MmrBand.of(-1));
    }

    @Test
    void containsMatchesOf(){
        for(int mmr : new int[]{0, 990, 999, 1000, 1910, 1999, 2000, 3000}){
            assertTrue(MmrBand.of(mmr).contains(mmr), "mmr=" + mmr);
        }
    }

}
