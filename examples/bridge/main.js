import {call, wasm} from '/__base/bridge.js';
import {hex} from './lib/format/1.0/index.js';

document.body.style.cssText = 'background:#101824;color:#78edce;font:18px/1.6 system-ui;padding:20px;white-space:pre-line';
document.body.textContent = 'Подключение Python…';

async function run() {
  const math = await wasm('./lib/math/1.0/add.wasm');
  const args = [19, 23];
  const [first, second] = await Promise.all([call('compute', args), call('compute', [1, 2])]);
  const result = math.add(...args);
  if (result !== 42 || first.sum !== result || second.sum !== 3) throw Error('Расхождение результатов');
  document.body.textContent = 'Python и WebAssembly · 19 + 23 = ' + result +
    '\nRust · CRC32 файла ' + hex(first.crc) + '\nJavaScript · ответы получены';
  console.log('BRIDGE_' + 'OK ' + hex(first.crc));
}
run().catch(error => {
  document.body.textContent = error.message;
  console.error(error.message);
});
