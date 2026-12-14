// Prism Player watch together, web edition: getting the room's video onto a <video> element, whatever
// it is. The browser plays what it can by itself (MP4, WebM; MKV in Chrome, Edge and Firefox; HLS in
// Safari). HLS elsewhere goes through hls.js. MKV that the browser cannot open (Safari) is repackaged
// as MP4 on the fly (mkv.js) and fed through Media Source Extensions — Managed Media Source on iPhone.
//
// Every way of playing reports the same few facts back, so the page can say plainly what went wrong.

import { MkvFile, Repackager, HttpSource, Blocked, Unsupported, audioName } from './mkv.js';

const MS = globalThis.ManagedMediaSource || globalThis.MediaSource;

/** Why the room's video cannot play here, in words for the viewer. */
export class CannotPlay extends Error {
  constructor(reason, detail = '') {
    super(reason);
    this.reason = reason;
    this.detail = detail;
  }
}

function extension(url) {
  try {
    const path = new URL(url).pathname.toLowerCase();
    const m = /\.([a-z0-9]{2,5})$/.exec(path);
    return m ? m[1] : '';
  } catch {
    return '';
  }
}

const isSafari = () => /^((?!chrome|android|crios|fxios|edg).)*safari/i.test(navigator.userAgent)
  || (/iP(hone|ad|od)/.test(navigator.userAgent));

/** Waits for the element to say whether it can play what it was given. */
function nativeOutcome(video, timeoutMs = 15000) {
  return new Promise((resolve) => {
    let done = false;
    const finish = (ok) => {
      if (done) return;
      done = true;
      video.removeEventListener('loadedmetadata', onMeta);
      video.removeEventListener('error', onError);
      clearTimeout(timer);
      resolve(ok);
    };
    const onMeta = () => finish(video.videoWidth > 0 || video.duration > 0);
    const onError = () => finish(false);
    video.addEventListener('loadedmetadata', onMeta);
    video.addEventListener('error', onError);
    const timer = setTimeout(() => finish(false), timeoutMs);
  });
}

/**
 * Plays {@code url} on {@code video}. Resolves with a handle: {kind, offset() seconds that the
 * element's time is ahead of the video's own, note (something to tell the viewer, or ''), destroy()}.
 * Rejects with {@link CannotPlay}.
 */
export async function openMedia(video, url, { onNote = () => {}, repackage = false } = {}) {
  let parsed;
  try {
    parsed = new URL(url);
  } catch {
    throw new CannotPlay('bad-link');
  }
  if (parsed.protocol === 'http:' && location.protocol === 'https:') {
    // A secure page may not load an insecure video at all.
    throw new CannotPlay('insecure');
  }
  if (!/^https?:$/.test(parsed.protocol)) throw new CannotPlay('bad-link');
  const ext = extension(url);

  if (ext === 'm3u8' || /\.m3u8(\?|$)/i.test(url)) return openHls(video, url);

  const native = async () => {
    video.removeAttribute('crossorigin');
    video.src = url;
    video.load();
    if (await nativeOutcome(video)) {
      watchForSilence(video, ext, onNote);
      return { kind: 'native', offset: () => 0, note: '', destroy() { video.removeAttribute('src'); video.load(); } };
    }
    video.removeAttribute('src');
    video.load();
    return null;
  };

  const mkvLikely = ext === 'mkv' || ext === 'mk3d';
  // Safari cannot open MKV itself: straight to repackaging. Everybody else tries their own player first.
  if (!repackage && !(mkvLikely && isSafari())) {
    const handle = await native();
    if (handle) return handle;
  }
  // Not something the browser opens by itself. Repackage it if it is MKV and we may read it.
  if (!MS) throw new CannotPlay(mkvLikely ? 'mkv-no-mse' : 'format');
  try {
    const player = new MkvPlayer(video, url, onNote);
    await player.start();
    return player.handle();
  } catch (e) {
    if (e instanceof CannotPlay) throw e;
    if (e instanceof Blocked) throw new CannotPlay(mkvLikely ? 'mkv-blocked' : 'blocked');
    if (e instanceof Unsupported) throw new CannotPlay(e.message === 'not matroska' ? 'format' : 'mkv-broken', e.message);
    throw new CannotPlay('format', String(e && e.message || e));
  }
}

/** Chrome plays an MKV's picture even when it cannot decode its sound (Dolby, DTS): say so. */
function watchForSilence(video, ext, onNote) {
  if (!('webkitAudioDecodedByteCount' in video)) return;
  let checks = 0;
  const timer = setInterval(() => {
    if (!video.isConnected) return clearInterval(timer);
    if (video.paused || video.currentTime < 1) return;
    checks++;
    if (video.webkitAudioDecodedByteCount > 0) return clearInterval(timer);
    if (checks >= 4) {
      clearInterval(timer);
      onNote('no-sound');
    }
  }, 1000);
}

async function openHls(video, url) {
  if (video.canPlayType('application/vnd.apple.mpegurl')) {
    video.src = url;
    if (await nativeOutcome(video)) return { kind: 'hls', offset: () => 0, note: '', destroy() { video.removeAttribute('src'); video.load(); } };
    throw new CannotPlay('blocked');
  }
  let Hls;
  try {
    Hls = (await import('https://cdn.jsdelivr.net/npm/hls.js@1.6/dist/hls.mjs')).default;
  } catch {
    throw new CannotPlay('format');
  }
  if (!Hls.isSupported()) throw new CannotPlay('format');
  const hls = new Hls({ enableWorker: true });
  const outcome = new Promise((resolve, reject) => {
    hls.on(Hls.Events.MANIFEST_PARSED, () => resolve());
    hls.on(Hls.Events.ERROR, (_, data) => {
      if (data.fatal) reject(new CannotPlay(data.type === Hls.ErrorTypes.NETWORK_ERROR ? 'blocked' : 'format'));
    });
  });
  hls.loadSource(url);
  hls.attachMedia(video);
  await outcome;
  return { kind: 'hls.js', offset: () => 0, note: '', destroy() { hls.destroy(); } };
}

/** What MP4 codec a Matroska audio track would become, to ask the browser before reading frames. */
function audioType(track) {
  if (track.codec.startsWith('A_AAC')) {
    const aot = track.priv && track.priv.length ? track.priv[0] >> 3 : 2;
    return `audio/mp4; codecs="mp4a.40.${aot === 31 ? 2 : aot}"`;
  }
  if (track.codec === 'A_AC3') return 'audio/mp4; codecs="ac-3"';
  if (track.codec === 'A_EAC3') return 'audio/mp4; codecs="ec-3"';
  if (track.codec === 'A_OPUS') return 'audio/mp4; codecs="opus"';
  if (track.codec === 'A_MPEG/L3') return 'audio/mp4; codecs="mp4a.6B"';
  return '';
}

const AHEAD_S = 60;
const RESUME_S = 30;
const BEHIND_S = 20;

/** MKV repackaged to MP4 on the fly, through Media Source Extensions. */
export class MkvPlayer {
  constructor(video, url, onNote) {
    this.video = video;
    this.url = url;
    this.onNote = onNote;
    this.source = new HttpSource(url);
    this.buffers = {};
    this.queues = { video: [], audio: [] };
    this.stopped = false;
    this.seekTo = -1;
    this.ended = false;
  }

  async start() {
    this.file = await new MkvFile(this.source).open();
    const types = (type) => !!type && MS.isTypeSupported(type);
    this.repack = new Repackager(this.file, { audioOk: (t) => types(audioType(t)), videoOk: types });
    const r = this.repack;
    if (!r.video) {
      const names = r.videoNames.map((c) => c.replace(/^V_/, '').replace(/\/.*$/, '')).join(', ');
      throw new CannotPlay('video-codec', names || 'none');
    }
    if (r.unplayableVideo) {
      throw new CannotPlay(r.videoCodec.dv && r.videoCodec.dv.profile === 5 ? 'dolby-vision' : 'video-codec',
        r.videoCodec.codec);
    }
    if (!r.audio) {
      const audios = this.file.tracks.filter((t) => t.type === 2);
      if (audios.length) this.onNote('no-sound', audioName(audios[0].codec));
    }

    this.ms = new MS();
    const managed = typeof ManagedMediaSource !== 'undefined' && this.ms instanceof ManagedMediaSource;
    if (managed) {
      // Required by iOS for a managed source: AirPlay would need a plain URL to hand over.
      this.video.disableRemotePlayback = true;
      this.ms.addEventListener('startstreaming', () => this.pump());
    }
    this.video.removeAttribute('crossorigin');
    this.video.src = URL.createObjectURL(this.ms);
    await new Promise((resolve) => this.ms.addEventListener('sourceopen', resolve, { once: true }));

    this.onSeeking = () => this.seeking();
    this.video.addEventListener('seeking', this.onSeeking);
    this.onTime = () => this.pump();
    this.video.addEventListener('timeupdate', this.onTime);
    this.at = { pos: this.file.firstCluster };
    this.loop();
    // Settled when the first picture is ready to show, or failed.
    await new Promise((resolve, reject) => {
      this.ready = resolve;
      this.fail = reject;
    });
  }

  handle() {
    return {
      kind: 'mkv',
      offset: () => this.repack.offset,
      note: '',
      destroy: () => this.destroy(),
    };
  }

  destroy() {
    this.stopped = true;
    this.source.abort();
    this.video.removeEventListener('seeking', this.onSeeking);
    this.video.removeEventListener('timeupdate', this.onTime);
    try { if (this.ms.readyState === 'open') this.ms.endOfStream(); } catch {}
    this.video.removeAttribute('src');
    this.video.load();
  }

  /** Seconds buffered ahead of the playhead. */
  ahead() {
    const b = this.buffers.video || this.buffers.audio;
    if (!b) return 0;
    const t = this.video.currentTime;
    for (let i = 0; i < b.buffered.length; i++) {
      if (b.buffered.start(i) <= t + 0.5 && b.buffered.end(i) > t) return b.buffered.end(i) - t;
    }
    return 0;
  }

  streamingAllowed() {
    return this.ms.streaming === undefined || this.ms.streaming;
  }

  /** Whether to stop reading for now: enough buffered, a jump asked for, or closed. */
  shouldPause() {
    if (this.stopped || this.seekTo >= 0) return true;
    if (!this.started) return false;
    if (this.queues.video.length + this.queues.audio.length > 8) return true;
    return this.ahead() > AHEAD_S || !this.streamingAllowed();
  }

  pump() {
    if (this.waiting && !this.stopped && (this.seekTo >= 0 || (this.ahead() < RESUME_S && this.streamingAllowed()))) {
      this.waiting();
    }
    this.trim();
  }

  async loop() {
    const r = this.repack;
    try {
      while (!this.stopped) {
        if (this.seekTo >= 0) await this.restartAt(this.seekTo);
        const result = await this.file.readBlocks(this.at, r.wanted(), (t, time, key, frames) => {
          for (const piece of r.push(t, time, key, frames)) this.enqueue(piece);
        }, () => this.shouldPause());
        if (this.stopped) return;
        if (result === 'end' && this.seekTo < 0) {
          for (const piece of r.finish()) this.enqueue(piece);
          await this.drained();
          if (this.seekTo < 0) {
            try { if (this.ms.readyState === 'open') this.ms.endOfStream(); } catch {}
            this.ended = true;
            // Wait for a jump back into the file, if one comes.
            await new Promise((resolve) => { this.waiting = resolve; });
            this.waiting = null;
            continue;
          }
        }
        if (this.seekTo < 0) {
          await new Promise((resolve) => { this.waiting = resolve; });
          this.waiting = null;
        }
      }
    } catch (e) {
      if (this.stopped || (e && e.name === 'AbortError')) {
        if (!this.stopped) this.loop();
        return;
      }
      if (this.fail) this.fail(e);
      else this.onNote('stopped', String(e && e.message || e));
    }
  }

  /** Read from the cluster before {@code time} (in the element's time), dropping what was half done. */
  async restartAt(time) {
    this.seekTo = -1;
    const r = this.repack;
    r.reset();
    this.queues.video = [];
    this.queues.audio = [];
    await this.drained();
    for (const b of Object.values(this.buffers)) {
      if (b.updating) await new Promise((res) => b.addEventListener('updateend', res, { once: true }));
      try {
        b.abort();
      } catch {}
    }
    const fileTime = Math.max(0, time - r.offset);
    this.at = { pos: this.file.clusterFor(fileTime, r.video && r.video.number) };
    if (this.ended) {
      this.ended = false;
      // Opened again for appending: after endOfStream the source reopens on the next append.
    }
  }

  seeking() {
    const t = this.video.currentTime;
    const b = this.buffers.video;
    if (b) {
      for (let i = 0; i < b.buffered.length; i++) {
        if (b.buffered.start(i) <= t && b.buffered.end(i) > t + 1) return;
      }
    }
    this.seekTo = t;
    this.source.abort();
    if (this.waiting) this.waiting();
  }

  enqueue(piece) {
    if (!this.buffers.video && !this.buffers.audio) {
      // Nothing can be appended until every buffer exists, and the audio one needs its first frame to
      // be described: hold the first pieces until then.
      (this.early = this.early || []).push(piece);
      if (this.repack.audio && !this.repack.audioCodec) return;
      this.createBuffers();
      const early = this.early;
      this.early = null;
      for (const p of early) this.enqueue(p);
      return;
    }
    if (!this.buffers[piece.type]) return;
    this.queues[piece.type].push(piece.data);
    this.feed(piece.type);
  }

  createBuffers() {
    const types = this.repack.mimeTypes();
    const init = this.repack.init();
    for (const kind of ['video', 'audio']) {
      if (!types[kind] || !init[kind]) continue;
      let b;
      try {
        b = this.ms.addSourceBuffer(types[kind]);
      } catch (e) {
        if (kind === 'video') throw new CannotPlay('video-codec', types[kind]);
        this.onNote('no-sound', audioName(this.repack.audio.codec));
        continue;
      }
      b.mode = 'segments';
      this.buffers[kind] = b;
      this.queues[kind].push(init[kind]);
      b.addEventListener('updateend', () => this.feed(kind));
      b.addEventListener('error', () => {});
    }
    const duration = this.file.duration * this.file.tick;
    if (duration > 0) {
      try { this.ms.duration = duration + this.repack.offset; } catch {}
    }
    this.started = true;
  }

  feed(kind) {
    const b = this.buffers[kind];
    const q = this.queues[kind];
    if (!b || b.updating || !q.length) {
      if (b && !b.updating && !q.length) this.checkReady();
      return;
    }
    if (this.ms.readyState !== 'open') {
      if (this.ms.readyState === 'ended') {
        // A jump after the end: appending reopens the source.
      } else return;
    }
    const data = q[0];
    try {
      b.appendBuffer(data);
      q.shift();
    } catch (e) {
      if (e && e.name === 'QuotaExceededError') {
        // Full: let go of what has been watched, and try again once that is done.
        this.trim(true);
        setTimeout(() => this.feed(kind), 500);
        return;
      }
      if (this.fail) this.fail(new CannotPlay('mkv-broken', String(e.message || e)));
    }
  }

  checkReady() {
    if (this.ready && this.video.readyState >= 1) {
      const r = this.ready;
      this.ready = null;
      this.fail = null;
      r();
    } else if (this.ready && this.buffers.video && this.buffers.video.buffered.length) {
      const r = this.ready;
      this.ready = null;
      this.fail = null;
      r();
    }
  }

  drained() {
    return new Promise((resolve) => {
      const check = () => {
        const busy = Object.entries(this.buffers).some(([k, b]) => b.updating || this.queues[k].length);
        if (!busy || this.stopped) resolve();
        else setTimeout(check, 100);
      };
      check();
    });
  }

  /** Lets go of what is well behind the playhead, so a long film does not fill memory. */
  trim(force = false) {
    const t = this.video.currentTime;
    for (const b of Object.values(this.buffers)) {
      if (b.updating || !b.buffered.length) continue;
      const start = b.buffered.start(0);
      const behind = force ? Math.max(1, BEHIND_S / 4) : BEHIND_S;
      if (t - start > behind + 5) {
        try { b.remove(start, t - behind); } catch {}
      }
    }
  }
}
