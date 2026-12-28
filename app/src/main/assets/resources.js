// Base 2.1. The cache owns one reference to each unmodified ArrayBuffer.
// Consumers own any decoded objects and GPU allocations derived from these bytes.
export class ResourceManager {
  constructor({maxBytes = 32 * 1024 * 1024, concurrency = 3, idleMs = 60000} = {}) {
    if (!Number.isSafeInteger(maxBytes) || maxBytes < 0 ||
        !Number.isSafeInteger(concurrency) || concurrency < 1 ||
        !Number.isSafeInteger(idleMs) || idleMs < 0) throw new RangeError('ResourceManager options');
    this.limit = maxBytes;
    this.concurrency = concurrency;
    this.idle = idleMs;
    this.cache = new Map();
    this.pending = new Map();
    this.queue = [];
    this.active = this.bytes = this.hits = this.evictions = 0;
  }
  _url(path) {
    const url = new URL(path, location.href);
    if (url.origin !== location.origin || url.protocol !== 'https:' ||
        url.username || url.password) throw new TypeError('Expected a local project URL');
    url.hash = '';
    return url;
  }
  _drop(key) {
    const item = this.cache.get(key);
    if (!item) return;
    this.bytes -= item.size;
    this.cache.delete(key);
    if (!this.cache.size) { clearTimeout(this.timer); this.timer = null; }
  }
  _evict(key) { this._drop(key); this.evictions++; }
  _expire() {
    if (!this.idle || !this.cache.size || this.timer) return;
    const first = this.cache.values().next().value;
    const wait = Math.max(1, this.idle - (performance.now() - first.time));
    this.timer = setTimeout(() => {
      this.timer = null;
      const now = performance.now();
      for (const [key,item] of this.cache) {
        if (now - item.time < this.idle) break;
        this._evict(key);
      }
      this._expire();
    }, Math.min(wait, 2147483647));
  }
  _store(key, data) {
    const size = data.byteLength;
    if (!size || size > this.limit) return;
    while (this.bytes + size > this.limit) this._evict(this.cache.keys().next().value);
    this.cache.set(key,{data,size,time:performance.now()});
    this.bytes += size;
    this._expire();
  }
  async _fetch(url, signal) {
    const response = await fetch(url,{signal,cache:'no-store'});
    if (!response.ok) throw Error('HTTP ' + response.status + ' ' + url);
    return response;
  }
  _pump() {
    while (this.active < this.concurrency && this.queue.length) {
      this.queue.sort((a,b) => b.priority - a.priority);
      const job = this.queue.shift();
      this.active++;
      this._fetch(job.key, job.controller.signal).then(r => r.arrayBuffer()).then(data => {
        if (this.pending.get(job.key) === job) this._store(job.key,data);
        job.resolve(data);
      }).catch(job.reject).finally(() => {
        if (this.pending.get(job.key) === job) this.pending.delete(job.key);
        this.active--;
        this._pump();
      });
    }
  }
  load(path, {priority = 0} = {}) {
    const key = this._url(path).href;
    const item = this.cache.get(key);
    if (item && item.data.byteLength && (!this.idle || performance.now()-item.time < this.idle)) {
      this.hits++;
      this.cache.delete(key);
      item.time = performance.now();
      this.cache.set(key,item);
      return Promise.resolve(item.data);
    }
    if (item) this._evict(key);
    const previous = this.pending.get(key);
    if (previous) {
      previous.priority = Math.max(previous.priority,priority);
      return previous.promise;
    }
    const job = {key,priority,controller:new AbortController()};
    job.promise = new Promise((resolve,reject) => Object.assign(job,{resolve,reject}));
    this.pending.set(key,job);
    this.queue.push(job);
    this._pump();
    return job.promise;
  }
  preload(paths, priority = -1) {
    return Promise.all(paths.map(path => this.load(path,{priority}).then(() => undefined)));
  }
  release(path) {
    const key = this._url(path).href;
    this._drop(key);
    const job = this.pending.get(key);
    if (!job) return;
    this.pending.delete(key);
    const i = this.queue.indexOf(job);
    if (i >= 0) this.queue.splice(i,1);
    job.controller.abort();
    job.reject(new DOMException('Resource released','AbortError'));
  }
  clear() {
    for (const key of this.pending.keys()) this.release(key);
    for (const key of this.cache.keys()) this._drop(key);
  }
  stats() {
    return {bytes:this.bytes, maxBytes:this.limit, cached:this.cache.size,
            active:this.active, queued:this.queue.length, hits:this.hits, evictions:this.evictions};
  }
  async read(path,offset,length,{signal} = {}) {
    if (![offset,length,offset+length].every(Number.isSafeInteger) || offset < 0 || length < 1)
      throw new RangeError('Invalid byte range');
    const url = this._url(path);
    url.searchParams.set('__base_slice',offset + ',' + length);
    const response = await this._fetch(url.href,signal);
    return response.arrayBuffer();
  }
  async *stream(path,{signal} = {}) {
    const response = await this._fetch(this._url(path).href,signal);
    if (!response.body) throw Error('ReadableStream unavailable. Use read()');
    const reader = response.body.getReader();
    try {
      for (;;) {
        const {done,value} = await reader.read();
        if (done) return;
        yield value;
      }
    } finally {
      try { await reader.cancel(); } finally { reader.releaseLock(); }
    }
  }
}
