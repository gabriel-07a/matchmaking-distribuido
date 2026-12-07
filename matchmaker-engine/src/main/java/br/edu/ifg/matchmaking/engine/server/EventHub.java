package br.edu.ifg.matchmaking.engine.server;

import br.edu.ifg.matchmaking.contracts.v1.MatchmakingEvent;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Central de eventos: guarda os streams SubscribeEvents abertos pelos routers
 * e entrega cada evento publicado a todos
 * (o subscribeEvents foi feito para manter a conexão aberta com o router para ficar enviando eventos)
 * o stream funcina quando um router chama SubscribeEvents, o gRPC entrega para a engine um
 * StreamObserver um "cano" por onde ela pode mandar quantas mensagens
 * quiser, a engine guarda esse cano aqui e não o fecha. Cada vez
 * que uma sala é formada, o evento MatchFound é escrito em todos os canos abertos.
 * É o "server streaming" do gRPC: a engine fala primeiro, sem o router perguntar.
 */
public final class EventHub {

    // Streams abertos, um Set concorrente porque routers se inscrevem
    // enquanto eventos são publicados
    private final Set<StreamObserver<MatchmakingEvent>> subscribers = ConcurrentHashMap.newKeySet();

    // Registra o stream de um router que acabou de chamar SubscribeEvents
    public void subscribe(StreamObserver<MatchmakingEvent> observer) {
        subscribers.add(observer);
        // No servidor, o observer é na verdade um ServerCallStreamObserver, que avisa
        // quando o cliente cancela, nesse caso tiramos
        // o stream da lista, para não ficar tentando mandar eventos para ninguém.
        if (observer instanceof ServerCallStreamObserver<MatchmakingEvent> call) {
            call.setOnCancelHandler(() -> subscribers.remove(observer));
        }
    }

    // manda o evento para todos os routers inscritos
    public void publish(MatchmakingEvent event) {
        for (StreamObserver<MatchmakingEvent> subscriber : subscribers) {
            try {
                // StreamObserver não é thread-safe, por isso duas threads chamando onNext ao mesmo
                // tempo no mesmo stream corrompem a mensagem, já com o synchronized garante um
                // envio por vez em cada stream. (onNext não bloqueia esperando a rede, o
                // gRPC só enfileira, então o lock é curto.)
                synchronized (subscriber) {
                    subscriber.onNext(event);
                }
            } catch (RuntimeException e) {
                // Stream quebrado, ex router caiu sem cancelar direito, descarta.
                subscribers.remove(subscriber);
            }
        }
    }

    //retorna quantos routers estão inscritos
    public int subscriberCount() {
        return subscribers.size();
    }
}
