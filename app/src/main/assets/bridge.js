// The host transfers one private port to this preview after the user approves Python.
const pending = new Map();
let number = 0;
const channel = new Promise(resolve => {
  function receive(event) {
    if (event.data !== 'base.rpc.1' || !event.ports.length) return;
    removeEventListener('message', receive);
    const port = event.ports[0];
    port.onmessage = ({data}) => {
      const reply = JSON.parse(data);
      const request = pending.get(reply.id);
      if (!request) return;
      pending.delete(reply.id);
      if (reply.error) request.reject(new Error(reply.error));
      else request.resolve(reply.result);
    };
    resolve(port);
  }
  addEventListener('message', receive);
});

export function call(method, params = null, timeout = 30000) {
  const id = ++number;
  return new Promise((resolve, reject) => {
    const data = JSON.stringify({id, method, params});
    const timer = setTimeout(() => {
      pending.delete(id);
      reject(new Error('Нет ответа Python: ' + method));
    }, timeout);
    pending.set(id, {
      resolve(value) { clearTimeout(timer); resolve(value); },
      reject(error) { clearTimeout(timer); reject(error); }
    });
    channel.then(port => {
      if (pending.has(id)) port.postMessage(data);
    });
  });
}

export async function wasm(path, imports = {}) {
  const response = await fetch(path);
  if (!response.ok) throw new Error('WASM: ' + response.status + ' ' + path);
  const {instance} = await WebAssembly.instantiate(await response.arrayBuffer(), imports);
  return instance.exports;
}
