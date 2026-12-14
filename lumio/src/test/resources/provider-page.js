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
const input = { account: { address: 'abc' }, chain: 'solana:mainnet', transaction: new Uint8Array([0, 127, 128, 255]) };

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
    const signed = [];
    for (const [feature, method, field] of [
      ['solana:signTransaction', 'signTransaction', 'signedTransaction'],
      ['solana:signAndSendTransaction', 'signAndSendTransaction', 'signature'],
    ]) {
      const signing = wallet.features[feature][method](input);
      const sent = posted[posted.length - 1];
      signed.push(sent.method + ' ' + JSON.stringify(sent.params));
      reply({ result: { outputs: [{ [field]: 'AH+A/w==' }] } });
      signed.push(Array.from((await signing)[0][field]).join(','));
      const refused = wallet.features[feature][method](input);
      reply(unsupported);
      codes.push(await refused.then(() => 'signed', (error) => method + ' ' + error.code));
    }
    codes.push(await wallet.features['solana:signTransaction'].signTransaction({}).then(() => 'signed', (error) => 'no account ' + error.code));
    Object.assign(seen, {
      late: late === wallet,
      connect: call.method + ' ' + call.params.silent,
      account: connected.accounts[0].address + ' ' + Array.from(connected.accounts[0].publicKey).join(','),
      changes,
      held: wallet.accounts.length,
      versions: ['solana:signTransaction', 'solana:signAndSendTransaction'].map((f) => wallet.features[f].supportedTransactionVersions),
      codes,
      signed,
    });
  }
  process.stdout.write(JSON.stringify(seen));
}
main();
