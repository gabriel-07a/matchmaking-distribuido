package br.edu.ifg.matchmaking.engine.queue;

/**
 * Resultado de colocar um ticket na fila. É do domínio, não do protobuf:
 * a camada gRPC (passo 3) traduz para o EnqueueStatus do contrato.
 */
public enum EnqueueOutcome {
    // entrou na fila
    ACCEPTED,
    // esse ticketId já está na fila
    DUPLICATE,
    // o jogador já tem outro ticket na fila
    ALREADY_QUEUED

}
