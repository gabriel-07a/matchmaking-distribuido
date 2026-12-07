package br.edu.ifg.matchmaking.engine.domain;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

public class MatchmakingConfigTest {
    private final MatchmakingConfig config = MatchmakingConfig.DEFAULT;

    @Test
    void windowStartsAt50(){
        assertEquals(50, config.windowFor(Duration.ZERO));
        assertEquals(50, config.windowFor(Duration.ofMillis(4_999)));
    }
    @Test
    void windowGrows25Every5Seconds() {
        assertEquals(75, config.windowFor(Duration.ofSeconds(5)));
        assertEquals(100, config.windowFor(Duration.ofSeconds(10)));
    }

    @Test
    void windowStopsAt400() {
        assertEquals(400, config.windowFor(Duration.ofSeconds(70))); // 50 + 14 * 25
        assertEquals(400, config.windowFor(Duration.ofMinutes(10)));
    }
    @Test
    void negativeWaitIsTreatedAsZero() {
        assertEquals(50, config.windowFor(Duration.ofMillis(-300)));
    }

    @Test
    void invalidConfigIsRejected(){
        assertThrows(IllegalArgumentException.class,
                () -> new MatchmakingConfig(1, 50, 25, Duration.ofSeconds(5), 400));
        assertThrows(IllegalArgumentException.class,
                () -> new MatchmakingConfig(5, 50, 25, Duration.ZERO, 400));
    }

}
