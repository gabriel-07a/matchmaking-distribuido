import ws from 'k6/ws';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

const queued = new Counter('jogadores_queued');
const pronto = new Counter('ready_check_recebido');
const erros = new Counter('erros_join');

export const options = {
  vus: 20,
  iterations: 200,
};

const URL = 'ws://localhost:8095/ws/matchmaking';

export default function () {
  const playerId = `k6-${__VU}-${__ITER}`;
  const mmr = 1200 + Math.floor(Math.random() * 600);

  const res = ws.connect(URL, {}, function (socket) {
    socket.on('open', function () {
      socket.send(JSON.stringify({
        type: 'JOIN',
        playerId: playerId,
        mmr: mmr,
        region: 'br-sp',
        ts: Date.now(),
      }));
    });

    socket.on('message', function (data) {
      const msg = JSON.parse(data);
      if (msg.type === 'QUEUED') {
        queued.add(1);
      } else if (msg.type === 'READY_CHECK') {
        pronto.add(1);
      } else {
        erros.add(1);
        console.log(`erro: ${data}`);
      }
      socket.close();
    });

    socket.setTimeout(function () {
      erros.add(1);
      socket.close();
    }, 5000);
  });

  check(res, { 'conexao 101': (r) => r && r.status === 101 });
}