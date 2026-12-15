'use strict';
// Runs both document-start scripts as one page gets them, with a stub bridge, and prints what the page then sees.
const fs = require('fs');
const vm = require('vm');
const [host, ...files] = process.argv.slice(2);
const events = new EventTarget();
const posted = [];
const bridge = { postMessage: (message) => posted.push(JSON.parse(message)) };
const window = {
  lumioBridge: bridge,
  addEventListener: (name, listener) => events.addEventListener(name, listener),
  dispatchEvent: (event) => events.dispatchEvent(event),
};
window.top = window;
let wallet = null;
events.addEventListener('wallet-standard:register-wallet', (event) => event.detail({ register: (found) => { wallet = found; } }));
const context = vm.createContext({ window, location: { protocol: 'https:', host }, crypto, CustomEvent, Uint8Array, setTimeout, atob, btoa });
files.forEach((file) => vm.runInContext(fs.readFileSync(file, 'utf8'), context));
const reply = (body) => bridge.onmessage({ data: JSON.stringify({ id: posted[posted.length - 1].id, ...body }) });
const unsupported = { error: { code: 4200, message: 'Lumio does not support this method.' } };

async function main() {
  const seen = { ethereum: !!window.ethereum, solana: !!wallet };
  if (wallet) {
    let late = null;
    events.dispatchEvent(new CustomEvent('wallet-standard:app-ready', { detail: { register: (found) => { late = found; } } }));
    const changes = [];
    const off = wallet.features['standard:events'].on('change', (change) => changes.push(change.accounts.length));
    const connecting = wallet.features['standard:connect'].connect({ silent: true });
    const call = posted[posted.length - 1];
    reply({ result: { accounts: [{ address: 'abc', publicKey: [1, 2, 3] }] } });
    const connected = await connecting;
    bridge.onmessage({ data: JSON.stringify({ event: 'disconnect' }) });
    off();
    const codes = [];
    for (const [feature, method] of [['solana:signTransaction', 'signTransaction'], ['solana:signAndSendTransaction', 'signAndSendTransaction']]) {
      const signing = wallet.features[feature][method]({});
      const sent = posted[posted.length - 1].method;
      reply(unsupported);
      codes.push(await signing.then(() => 'signed', (error) => sent + ' ' + error.code));
    }
    const signMessage = wallet.features['solana:signMessage'].signMessage;
    const account = { address: 'abc' };
    const signed = signMessage({ account, message: new Uint8Array([0, 104, 255]) });
    await new Promise((resolve) => setTimeout(resolve, 0));
    const asked = posted[posted.length - 1];
    reply({ result: { signedMessage: 'AGj/', signature: 'AQI=' } });
    const [output] = await signed;
    const before = posted.length;
    const two = await signMessage({ account, message: new Uint8Array(1) }, { account, message: new Uint8Array(1) }).catch((error) => error.code);
    Object.assign(seen, {
      signMessage: [asked.method, asked.params.account, asked.params.message, Array.from(output.signedMessage), Array.from(output.signature), two, posted.length - before],
      late: late === wallet,
      connect: call.method + ' ' + call.params.silent,
      account: connected.accounts[0].address + ' ' + Array.from(connected.accounts[0].publicKey).join(','),
      changes,
      held: wallet.accounts.length,
      versions: ['solana:signTransaction', 'solana:signAndSendTransaction'].map((f) => wallet.features[f].supportedTransactionVersions),
      codes,
    });
  }
  process.stdout.write(JSON.stringify(seen));
}
main();
