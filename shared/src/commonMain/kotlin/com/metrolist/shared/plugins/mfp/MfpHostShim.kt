package com.metrolist.shared.plugins.mfp

/**
 * JavaScript half of the experimental iOS host for `.mfp` plugins (MetroFuse plugin API 1.1.0).
 *
 * It builds the `host` object that a plugin's `init(host)` receives. Registrations (Home, search,
 * catalog, lyrics, audio, metadata, services, actions) are kept in JavaScript, and Kotlin calls them
 * through `__mf.invoke`. I/O goes through the `__mfNative` object that [MfpRuntime] defines:
 * log, http, storage and settings. Everything crosses the boundary as JSON text.
 *
 * Unsupported parts of the API (player control, queue, host UI, events) are present so plugins
 * load, but they reject or do nothing, as the plugin docs allow for unsupported controls.
 */
internal const val MFP_HOST_SHIM: String = """
(() => {
  const native = globalThis.__mfNative;
  const reg = {
    home: null, login: null, search: {}, catalog: {}, lyrics: {}, audio: {}, metadata: {},
    services: {}, actions: {}, ui: {}
  };
  const listeners = {};
  const fn = (value, what) => {
    if (typeof value !== 'function') throw new TypeError(what + ' must be a function');
    return value;
  };
  const unsupported = name => async () => { throw new Error(name + ' is not available on iOS yet'); };
  const host = {
    home(callback) { reg.home = fn(callback, 'home callback'); },
    login(callbacks) { reg.login = callbacks; },
    loginState(state) { native.loginState(JSON.stringify(state ?? {})); },
    audioSource(id, capabilities, resolve) { reg.audio[String(id)] = fn(resolve, 'audio resolver'); },
    audio(id, resolve) { reg.audio[String(id)] = fn(resolve, 'audio resolver'); },
    metadataSource(id, resolve) { reg.metadata[String(id)] = fn(resolve, 'metadata resolver'); },
    metadata(resolve) { reg.metadata['legacy'] = fn(resolve, 'metadata resolver'); },
    lyrics(id, resolve) { reg.lyrics[String(id)] = fn(resolve, 'lyrics resolver'); },
    search(id, search) { reg.search[String(id)] = fn(search, 'search callback'); },
    catalog(id, callbacks) {
      const c = callbacks ?? {};
      if (typeof c.album !== 'function' && typeof c.artist !== 'function' && typeof c.playlist !== 'function') {
        throw new TypeError('catalog needs at least one callback');
      }
      reg.catalog[String(id)] = c;
    },
    service(name, callback) { reg.services[String(name)] = fn(callback, 'service callback'); },
    async call(name, request) {
      const service = reg.services[String(name)];
      if (service) return await service(request);
      throw new Error('Service ' + name + ' is not available on iOS yet');
    },
    action(id, callback) { reg.actions[String(id)] = fn(callback, 'action callback'); },
    ui(point, tree, layer) { reg.ui[String(point)] = { tree, layer: layer ?? 'REPLACE' }; },
    patch() {},
    on(event, callback) {
      const key = String(event);
      fn(callback, 'event listener');
      (listeners[key] = listeners[key] || []).push(callback);
      return () => { listeners[key] = (listeners[key] || []).filter(x => x !== callback); };
    },
    async emit() {},
    log(message) { native.log(String(message)); },
    playerState() { return { track: null, playing: false, position: 0, queue: [] }; },
    playerCapabilities() { return []; },
    player: unsupported('Player control'),
    playTracks: unsupported('Queue replacement'),
    addToQueue: unsupported('Adding to the queue'),
    async track() { return null; },
    async http(request) { return JSON.parse(await native.http(JSON.stringify(request ?? {}))); },
    storage: {
      async get(key) { const v = native.storageGet(String(key)); return v == null ? null : JSON.parse(v); },
      async set(key, value) { native.storageSet(String(key), JSON.stringify(value === undefined ? null : value)); },
      async remove(key) { native.storageRemove(String(key)); }
    },
    settings: {
      async all() { return JSON.parse(native.settingsAll()); },
      async get(key) { const v = native.settingsGet(String(key)); return v == null ? null : JSON.parse(v); },
      async set(key, value) { native.settingsSet(String(key), JSON.stringify(value === undefined ? null : value)); }
    }
  };
  const first = table => { const keys = Object.keys(table); return keys.length ? table[keys[0]] : null; };
  globalThis.__mf = {
    host,
    capabilities() {
      return JSON.stringify({
        home: reg.home !== null, login: reg.login !== null,
        search: Object.keys(reg.search), catalog: Object.keys(reg.catalog), lyrics: Object.keys(reg.lyrics),
        audio: Object.keys(reg.audio), metadata: Object.keys(reg.metadata), services: Object.keys(reg.services)
      });
    },
    async start() {
      const plugin = globalThis.plugin;
      if (!plugin || typeof plugin.init !== 'function') throw new Error('The entry module must set globalThis.plugin with init(host)');
      await plugin.init(host);
    },
    async dispose() {
      const plugin = globalThis.plugin;
      if (plugin && typeof plugin.dispose === 'function') await plugin.dispose();
    },
    async invoke(kind, argument) {
      switch (kind) {
        case 'home':
          if (!reg.home) throw new Error('This plugin has no Home');
          return (await reg.home(argument)) ?? [];
        case 'search': {
          const search = first(reg.search);
          if (!search) throw new Error('This plugin has no search');
          return (await search(argument)) ?? { tracks: [], albums: [], artists: [] };
        }
        case 'catalog': {
          const catalog = first(reg.catalog);
          const lookup = catalog && catalog[argument.kind];
          if (typeof lookup !== 'function') return null;
          return (await lookup(argument.id)) ?? null;
        }
        case 'audio': {
          const resolve = first(reg.audio);
          if (!resolve) throw new Error('This plugin has no audio source');
          return (await resolve(argument)) ?? null;
        }
        default:
          throw new Error('Unknown request ' + kind);
      }
    }
  };
})();
"""
