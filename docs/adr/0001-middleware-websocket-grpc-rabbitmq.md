# ADR-0001: Middleware de comunicação: WebSocket, gRPC e RabbitMQ

- **Status:** Aprovado, implementado parcialmente (ver ADR-0010)
- **Data:** 2026-11-19
- **Dono:** Ambos
- **Requisito do edital:** 1 (middleware de comunicação com escolha justificada)

## Contexto

O sistema tem três tipos de comunicação com necessidades diferentes:

1. **Jogador ↔ sistema.** O servidor precisa **avisar o jogador sem ele perguntar** (`READY_CHECK`, `MATCH_STARTED`). O cliente é um navegador (tela da demo) ou o k6.
2. **Serviço ↔ serviço**, no caminho principal (entrar na fila, votar, replicar, medir carga). Precisa de baixa latência, resposta imediata e contrato tipado.
3. **Comunicação que precisa sobreviver à falha de quem a enviou.** O timer do Ready Check (ADR-0005) e os eventos trocados com o jogo (ADR-0009) não podem morrer junto com o processo que os criou.

## Decisão

Um mecanismo por tipo de comunicação:

| Trecho | Mecanismo | Motivo |
|---|---|---|
| Jogador ↔ router | **WebSocket** (JSON) | Conexão bidirecional aberta: o servidor envia eventos na hora, sem polling. Navegador e k6 suportam nativamente |
| Router ↔ engine, engine ↔ engine | **gRPC** (protobuf) | Chamada síncrona rápida, contrato único em `contracts/*.proto`, prazos (*deadlines*) e códigos de erro prontos, streaming para eventos |
| Timer do Ready Check, eventos do jogo | **RabbitMQ** (AMQP, quorum queues) | Comunicação indireta: a mensagem existe sozinha no broker, replicada, mesmo se o remetente cair |

O router faz a tradução: recebe JSON pelo WebSocket e chama o engine por gRPC.

Chamadas gRPC previstas: `Enqueue`, `Leave`, `Vote`, `GetLoad`, `Replicate`, `Heartbeat`, `BorrowCandidates`, `ConfirmBorrow` e o stream `SubscribeEvents`.

## Alternativas consideradas

- **RabbitMQ para tudo.** Descartado: acrescenta um salto e persistência replicada no caminho principal, que precisa responder em milissegundos. Ordem e latência de uma fila não servem para entrar na fila ou votar.
- **gRPC para tudo.** Descartado: o timer do Ready Check ficaria na memória do engine e morreria com ele. Falta desacoplamento no tempo entre remetente e destinatário.
- **Kafka.** Descartado: é um log distribuído para alto volume e reprocessamento. Não precisamos disso, e a operação é bem mais pesada. Não oferece TTL e dead letter como o RabbitMQ.
- **ZeroMQ.** Descartado: sem broker, não oferece persistência, DLX nem filas replicadas.
- **MQTT.** Descartado: pensado para dispositivos IoT, sem os recursos de confirmação e dead letter de que precisamos.
- **Java RMI.** Descartado: preso a Java, sem push ao navegador, sem contrato independente de linguagem.
- **SSE em vez de WebSocket.** Seria viável para o sentido servidor → cliente. Preferimos WebSocket porque os dois sentidos usam a mesma conexão e o router mantém uma sessão por jogador.

## Consequências

- **Positivas:** cada protocolo é usado onde é mais forte; o contrato gRPC impede que router e engine divirjam em silêncio (o build quebra); a justificativa do RabbitMQ é técnica e demonstrável (ADR-0005).
- **Negativas:** três protocolos aumentam a superfície a aprender e depurar; o router precisa traduzir; entrega *pelo menos uma vez* do RabbitMQ obriga o código a ser **idempotente**.
- **Observação:** pelo edital, o gRPC por si só já cumpriria o requisito de middleware. O RabbitMQ é uma escolha de projeto com motivo próprio, não uma obrigação.

## Como validar

- Teste de falha: derrubar o engine com um Ready Check aberto e mostrar que o timer sobrevive (cenário do ADR-0005).
- Teste de contrato: alterar um campo no `.proto` sem atualizar o outro serviço e confirmar que o build falha.

## Situação na entrega (2026-12-07)

A entrega usa **WebSocket** entre jogador e router e **gRPC** entre router e engine e entre engines. Isso cumpre o requisito 1: o gRPC é o middleware que liga os componentes distribuídos, escolhido pela baixa latência, pelo contrato tipado em `.proto`, pelos *deadlines* e pelo streaming de eventos.

O **RabbitMQ não foi implantado**. Ele servia ao timer do Ready Check e aos eventos com o jogo (ADRs 0005 e 0009), que foram adiados. Das chamadas gRPC previstas, estão implementadas `Enqueue`, `GetLoad`, `SubscribeEvents`, `Replicate` e `Heartbeat`. `Leave` e `Vote` respondem `UNIMPLEMENTED`, e o empréstimo (`BorrowCandidates`, `ConfirmBorrow`) foi adiado.

## Referências

- Coulouris et al., *Sistemas Distribuídos: Conceitos e Projeto*, 5. ed., cap. 6 (comunicação indireta, filas de mensagens).
- Tanenbaum e van Steen, *Distributed Systems*, 4. ed., cap. 4 (comunicação).
- Documentação do RabbitMQ (confirmações, dead letter exchanges, quorum queues) e do gRPC.
