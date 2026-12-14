package app.lumio.market.provider

import app.lumio.BuildConfig
import app.lumio.market.MarketApps
import app.lumio.market.MarketChainFamily

/**
 * The script a browser page gets at document start: an EIP-1193 provider, announced by EIP-6963, that sends each request to [EvmProvider] through
 * the object that the WebView's message listener adds under [BRIDGE_NAME] (`addWebMessageListener`: `postMessage` and `onmessage`). It does nothing
 * in a frame, on a page that is not https and on a listed Solana app, which gets [SolanaProviderScript] instead; [EvmProvider] checks both again on what the WebView reports.
 */
object ProviderScript {
    const val BRIDGE_NAME = "lumioBridge"

    /** The AirVault mark on its ink ground, as the announced provider's icon. */
    internal const val ICON = "data:image/svg+xml;base64,PHN2ZyB4bWxucz0iaHR0cDovL3d3dy53My5vcmcvMjAwMC9zdmciIHZpZXdCb3g9IjAgMCA5NiA5NiI+PHJlY3Qgd2lkdGg9Ijk2IiBoZWlnaHQ9Ijk2IiBmaWxsPSIjMkIyNTMwIi8+PHBhdGggZD0iTTQ4IDI1LjZMODIuNjQgNDUuNkw0OCA2NS42TDEzLjM2IDQ1LjZaIiBmaWxsPSIjOERCQkZGIi8+PHBhdGggZD0iTTEzLjM2IDQ1LjZMNDggNjUuNkw0OCA4OEwxMy4zNiA2OFoiIGZpbGw9IiMzRjdCRTAiLz48cGF0aCBkPSJNODIuNjQgNDUuNkw0OCA2NS42TDQ4IDg4TDgyLjY0IDY4WiIgZmlsbD0iIzJBNTZBOCIvPjxwYXRoIGQ9Ik00OCA4TDgyLjY0IDI4TDQ4IDQ4TDEzLjM2IDI4WiIgZmlsbD0iIzhEQkJGRiIvPjxwYXRoIGQ9Ik0xMy4zNiAyOEw0OCA0OEw0OCA1NkwxMy4zNiAzNloiIGZpbGw9IiMzRjdCRTAiLz48cGF0aCBkPSJNODIuNjQgMjhMNDggNDhMNDggNTZMODIuNjQgMzZaIiBmaWxsPSIjMkE1NkE4Ii8+PHBhdGggZD0iTTQ4IDQ3TDUwLjg4IDUxLjVMNDggNTZMNDUuMTIgNTEuNVoiIGZpbGw9IiNGMkExNEEiLz48L3N2Zz4="

    /** The hosts of the listed Solana apps as `location.host` writes them, by the rule of [app.lumio.market.ListedOrigins]. */
    private val SOLANA_HOSTS = MarketApps.listed(BuildConfig.DEBUG).filter { it.chainFamily == MarketChainFamily.SOLANA }
        .map { it.domain.removePrefix("www.") }.distinct().flatMap { listOf(it, "www.$it") }.joinToString(",") { "'$it'" }

    /**
     * The start of both scripts, which every page gets: it stops in a frame, on a page that is not https and without the bridge, and `solanaPage`
     * says which of the two goes on. `request` sends one call and `settle` ends it with the reply.
     */
    internal val PRELUDE: String = """
          if (window !== window.top || location.protocol !== 'https:') return;
          var bridge = window.BRIDGE_NAME;
          if (!bridge) return;
          var solanaPage = [SOLANA_HOSTS].indexOf(location.host) !== -1;
          var send = bridge.postMessage.bind(bridge);
          var session = crypto.randomUUID();
          var count = 0;
          var waiting = new Map();

          function failure(code, message, data) {
            var error = new Error(message);
            error.code = code;
            if (data !== undefined) error.data = data;
            return error;
          }

          function request(method, params) {
            return new Promise(function (resolve, reject) {
              var id = session + ':' + (++count);
              waiting.set(id, { resolve: resolve, reject: reject });
              send(JSON.stringify({ id: id, method: method, params: params }));
            });
          }

          function settle(message) {
            var call = waiting.get(message.id);
            if (!call) return;
            waiting.delete(message.id);
            if (message.error) call.reject(failure(message.error.code, message.error.message, message.error.data));
            else call.resolve(message.result);
          }
    """.trimIndent().replace("BRIDGE_NAME", BRIDGE_NAME).replace("SOLANA_HOSTS", SOLANA_HOSTS)

    val source: String = """
        (function () {
          'use strict';
          PRELUDE
          if (solanaPage) return;
          var listeners = new Map();

          function emit(name, value) {
            (listeners.get(name) || []).slice().forEach(function (listener) {
              try {
                listener(value);
              } catch (e) {
                setTimeout(function () { throw e; });
              }
            });
          }

          bridge.onmessage = function (event) {
            var message = JSON.parse(event.data);
            if (message.event) {
              emit(message.event, message.data);
              return;
            }
            settle(message);
          };

          var provider = {
            isLumio: true,
            request: function (args) {
              if (!args || typeof args.method !== 'string') return Promise.reject(failure(-32602, 'Invalid request.'));
              return request(args.method, args.params);
            },
            on: function (name, listener) {
              listeners.set(name, (listeners.get(name) || []).concat(listener));
              return provider;
            },
            removeListener: function (name, listener) {
              listeners.set(name, (listeners.get(name) || []).filter(function (held) { return held !== listener; }));
              return provider;
            }
          };

          var detail = Object.freeze({
            info: Object.freeze({ uuid: crypto.randomUUID(), name: 'Lumio', icon: 'ICON', rdns: 'com.alshukran.lumio' }),
            provider: provider
          });
          function announce() {
            window.dispatchEvent(new CustomEvent('eip6963:announceProvider', { detail: detail }));
          }
          if (!window.ethereum) window.ethereum = provider;
          window.addEventListener('eip6963:requestProvider', announce);
          announce();
        })();
    """.trimIndent().replace("PRELUDE", PRELUDE).replace("ICON", ICON)
}
