// 5 jogadores de uma faixa conectados até receberem o READY_CHECK (ou 8 s)
// uso: k6 run -e MMR=500 -e PREFIX=prata load-tests/sala.js
import ws from 'k6/ws';
import { Counter } from 'k6/metrics';
const queued = new Counter('queued');
const ready = new Counter('ready_check');
export const options = { vus: 5, iterations: 5 };
const MMR = parseInt(__ENV.MMR || '500');
const PREFIX = __ENV.PREFIX || 'p';
export default function () {
  ws.connect('ws://localhost:8080/ws/matchmaking', {}, function (socket) {
    socket.on('open', () => socket.send(JSON.stringify({
      type: 'JOIN', playerId: `${PREFIX}${__VU}`, mmr: MMR + __VU, region: 'br-sp', ts: Date.now() })));
    socket.on('message', (data) => {
      const msg = JSON.parse(data);
      if (msg.type === 'QUEUED') queued.add(1);
      else if (msg.type === 'READY_CHECK') { ready.add(1); socket.close(); }
      else console.log(data);
    });
    socket.setTimeout(() => socket.close(), 8000);
  });
}
