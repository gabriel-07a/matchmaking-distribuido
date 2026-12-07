// 3 jogadores de PRATA que ficam esperando (sala precisa de 5), usado no teste de failover
import ws from 'k6/ws';
export const options = { vus: 3, iterations: 3 };
export default function () {
  ws.connect('ws://localhost:8080/ws/matchmaking', {}, function (socket) {
    socket.on('open', () => socket.send(JSON.stringify({type:'JOIN', playerId:`esp${__VU}`, mmr: 700 + __VU, region:'br-sp', ts: Date.now()})));
    socket.on('message', (d) => { console.log(`esp${__VU} <- ${d}`); if (JSON.parse(d).type === 'READY_CHECK') socket.close(); });
    socket.setTimeout(() => socket.close(), 60000);
  });
}
