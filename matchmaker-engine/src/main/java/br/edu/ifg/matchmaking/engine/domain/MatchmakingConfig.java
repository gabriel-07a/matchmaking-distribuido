package br.edu.ifg.matchmaking.engine.domain;

import java.time.Duration;
import java.util.Objects;

/**
 * Parâmetros do pareamento (ADR-0009). Ficam num objeto só para os testes
 * poderem usar valores diferentes e para virem de variáveis de ambiente depois.
 */
public record MatchmakingConfig(
        int playersPerMatch, //quantos jogadores são necessários para criar uma partida
        int initialWindow,//essa é a janela inicial de tolerância de diferença de rank do jogador para outros q tbm estão buscando partida
        int windowStep,//janela que aumenta a cada tempo na tolerância
        Duration windowStepInterval,//de quanto em quanto tempo o a janela aumenta
        int maxWindow //é o maxímo de que uma janela pode ir
) {
    public static final MatchmakingConfig DEFAULT = new MatchmakingConfig(5, 50, 25, Duration.ofSeconds(5), 400);

    public MatchmakingConfig {
        Objects.requireNonNull(windowStepInterval, "windowStepInterval");
        if(playersPerMatch < 2){
            throw new IllegalArgumentException("playersPerMatch must be >= 2");
        }
        if(initialWindow < 0 || windowStep < 0){
            throw new IllegalArgumentException("window values must be >= 0");
        }
        if(maxWindow < initialWindow){
            throw new IllegalArgumentException("maxWindow must be >= initialWindow");
        }
        if(windowStepInterval.isZero() || windowStepInterval.isNegative()){
            throw new IllegalArgumentException("windowStepInterval must be positive");
        }

    }

    //recebe o tempo que o jogador está esperando e calcula a janela de mmr dele
    public int windowFor(Duration waited){
        if (waited.isNegative()){
            waited = Duration.ZERO;
        }
        long steps = waited.toMillis() / windowStepInterval.toMillis();
        long window = initialWindow + steps * windowStep;
        return (int) Math.min(window, maxWindow); //o min garante q o resultado nunca passe do maxWindow
    }
}
