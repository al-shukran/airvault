package app.lumio.market.provider

/**
 * The script a page of a listed Solana app gets at document start: a wallet of the Wallet Standard 1.0.0 (@wallet-standard/base 1.1.1, the features of
 * @solana/wallet-standard-features 1.5.0), which sends its requests to [SolanaProvider] through the bridge of [ProviderScript]. It adds no
 * object to `window`. Its signing features declare the transaction versions that Lensly reads, legacy and 0, and no other.
 */
object SolanaProviderScript {
    val source: String = """
        (function () {
          'use strict';
          PRELUDE
          if (!solanaPage) return;

          var CHAINS = Object.freeze(['solana:mainnet']);
          var VERSIONS = Object.freeze(['legacy', 0]);
          var SIGNING = Object.freeze(['solana:signTransaction', 'solana:signAndSendTransaction', 'solana:signMessage']);
          var accounts = Object.freeze([]);
          var listeners = [];

          bridge.onmessage = function (event) {
            var message = JSON.parse(event.data);
            if (message.event === 'disconnect') hold([]);
            else settle(message);
          };

          function hold(found) {
            var next = found.map(function (account) {
              var held = accounts.filter(function (a) { return a.address === account.address; })[0];
              return held || Object.freeze({
                address: account.address,
                publicKey: new Uint8Array(account.publicKey),
                chains: CHAINS,
                features: SIGNING
              });
            });
            if (next.length === accounts.length && next.every(function (a, i) { return a === accounts[i]; })) return;
            accounts = Object.freeze(next);
            listeners.slice().forEach(function (listener) {
              try {
                listener({ accounts: accounts });
              } catch (e) {
                setTimeout(function () { throw e; });
              }
            });
          }

          function sign(method, field) {
            return function () {
              var inputs;
              try {
                inputs = Array.prototype.map.call(arguments, function (input) {
                  return { account: input.account.address, chain: input.chain, transaction: encode(input.transaction) };
                });
              } catch (e) {
                return Promise.reject(failure(-32602, 'Invalid request.'));
              }
              return request(method, { inputs: inputs }).then(function (result) {
                return result.outputs.map(function (output) {
                  var signed = {};
                  signed[field] = decode(output[field]);
                  return signed;
                });
              });
            };
          }

          function encode(bytes) {
            var text = '';
            for (var i = 0; i < bytes.length; i++) text += String.fromCharCode(bytes[i]);
            return btoa(text);
          }

          function decode(text) {
            return Uint8Array.from(atob(text), function (c) { return c.charCodeAt(0); });
          }

          // One message a call: each signature is its own scan.
          function signMessage(input) {
            if (arguments.length !== 1) return Promise.reject(failure(4200, 'Lumio does not support this method.'));
            return Promise.resolve().then(function () {
              return request('signMessage', { account: input.account.address, message: encode(input.message) });
            }).then(function (result) {
              return [Object.freeze({
                signedMessage: decode(result.signedMessage),
                signature: decode(result.signature),
                signatureType: 'ed25519'
              })];
            });
          }

          var wallet = Object.freeze({
            version: '1.0.0',
            name: 'Lumio',
            icon: 'ICON',
            chains: CHAINS,
            get accounts() { return accounts; },
            features: Object.freeze({
              'standard:connect': Object.freeze({
                version: '1.0.0',
                connect: function (input) {
                  return request('connect', { silent: !!(input && input.silent) }).then(function (result) {
                    hold(result.accounts);
                    return { accounts: accounts };
                  });
                }
              }),
              'standard:events': Object.freeze({
                version: '1.0.0',
                on: function (name, listener) {
                  if (name !== 'change') return function () {};
                  listeners = listeners.concat(listener);
                  return function () {
                    listeners = listeners.filter(function (held) { return held !== listener; });
                  };
                }
              }),
              'solana:signTransaction': Object.freeze({
                version: '1.0.0',
                supportedTransactionVersions: VERSIONS,
                signTransaction: sign('signTransaction', 'signedTransaction')
              }),
              'solana:signAndSendTransaction': Object.freeze({
                version: '1.0.0',
                supportedTransactionVersions: VERSIONS,
                signAndSendTransaction: sign('signAndSendTransaction', 'signature')
              }),
              'solana:signMessage': Object.freeze({
                version: '1.1.0',
                signMessage: signMessage
              })
            })
          });

          function register(api) {
            api.register(wallet);
          }
          window.addEventListener('wallet-standard:app-ready', function (event) { register(event.detail); });
          window.dispatchEvent(new CustomEvent('wallet-standard:register-wallet', { detail: register }));
        })();
    """.trimIndent().replace("PRELUDE", ProviderScript.PRELUDE).replace("ICON", ProviderScript.ICON)
}
