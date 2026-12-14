// Prism Player watch together, web edition: MKV (Matroska) repackaged as fragmented MP4 in the
// browser, so a browser that cannot open MKV itself (Safari on iPhone, iPad and Mac) can still play
// one. Nothing is re-encoded: the same video and audio frames are moved from one container to the
// other, which costs next to nothing and loses nothing.
//
// Works when the video's server lets a web page read the file (CORS, with byte ranges). Video: H.264,
// HEVC (and Dolby Vision on HEVC), AV1. Audio: AAC, AC-3, E-AC-3, Opus, MP3. Not DTS, TrueHD, FLAC
// or Vorbis: browsers cannot decode those, and converting them is not something a phone can do while
// playing. Plain JavaScript, no dependencies; runs in Node too, for the tests.

// ---- Matroska element ids ------------------------------------------------------------------------

const ID = {
  EBML: 0x1a45dfa3, Segment: 0x18538067, SeekHead: 0x114d9b74, Seek: 0x4dbb, SeekID: 0x53ab,
  SeekPosition: 0x53ac, Info: 0x1549a966, TimestampScale: 0x2ad7b1, Duration: 0x4489,
  Tracks: 0x1654ae6b, TrackEntry: 0xae, TrackNumber: 0xd7, TrackType: 0x83, CodecID: 0x86,
  CodecPrivate: 0x63a2, DefaultDuration: 0x23e383, FlagDefault: 0x88, FlagEnabled: 0xb9,
  Language: 0x22b59c, Name: 0x536e, CodecDelay: 0x56aa, Video: 0xe0, PixelWidth: 0xb0,
  PixelHeight: 0xba, Audio: 0xe1, SamplingFrequency: 0xb5, OutputSamplingFrequency: 0x78b5,
  Channels: 0x9f, BitDepth: 0x6264, ContentEncodings: 0x6d80, ContentEncoding: 0x6240,
  ContentCompression: 0x5034, ContentCompAlgo: 0x4254, ContentCompSettings: 0x4255,
  ContentEncryption: 0x5035, BlockAdditionMapping: 0x41e4, BlockAddIDType: 0x41e7,
  BlockAddIDExtraData: 0x41ed, Cluster: 0x1f43b675, Timestamp: 0xe7, SimpleBlock: 0xa3,
  BlockGroup: 0xa0, Block: 0xa1, BlockDuration: 0x9b, ReferenceBlock: 0xfb, Cues: 0x1c53bb6b,
  CuePoint: 0xbb, CueTime: 0xb3, CueTrackPositions: 0xb7, CueTrack: 0xf7,
  CueClusterPosition: 0xf1,
};

const MASTER = new Set([ID.Segment, ID.SeekHead, ID.Seek, ID.Info, ID.Tracks, ID.TrackEntry,
  ID.Video, ID.Audio, ID.ContentEncodings, ID.ContentEncoding, ID.ContentCompression,
  ID.BlockAdditionMapping, ID.Cluster, ID.BlockGroup, ID.Cues, ID.CuePoint, ID.CueTrackPositions]);

export class Unsupported extends Error {}

// ---- Reading bytes from wherever the file is -----------------------------------------------------

/** A file read by byte ranges over HTTP. Throws {@link Blocked} when the server will not let a web
 *  page read it (no CORS), which is the one reason this cannot be helped from the browser. */
export class HttpSource {
  constructor(url) {
    this.url = url;
    this.size = -1;
    this.controller = null;
  }

  async read(start, length) {
    const end = this.size > 0 ? Math.min(this.size, start + length) - 1 : start + length - 1;
    if (this.size > 0 && start >= this.size) return new Uint8Array(0);
    let response;
    this.controller = new AbortController();
    try {
      response = await fetch(this.url, {
        headers: { Range: `bytes=${start}-${end}` },
        signal: this.controller.signal,
      });
    } catch (e) {
      if (e && e.name === 'AbortError') throw e;
      throw new Blocked('read');
    }
    if (response.status === 200 && (start > 0 || this.size < 0 || this.size > length)) {
      // A server that ignores ranges sends the whole file: unusable for this, and never to be read
      // to the end (it may be gigabytes).
      try { response.body?.cancel?.(); } catch {}
      this.controller.abort();
      throw new Unsupported('ranges');
    }
    if (!response.ok && response.status !== 206) throw new Unsupported(`http ${response.status}`);
    const range = response.headers.get('Content-Range');
    if (range) {
      const total = /\/(\d+)\s*$/.exec(range);
      if (total) this.size = parseInt(total[1], 10);
    } else if (response.status === 200) {
      const length = response.headers.get('Content-Length');
      if (length) this.size = parseInt(length, 10);
    }
    return new Uint8Array(await response.arrayBuffer());
  }

  abort() {
    this.controller?.abort();
  }
}

export class Blocked extends Error {}

// ---- EBML ----------------------------------------------------------------------------------------

/** An element header at {@code pos} in {@code buf}: id, data size (-1 when unknown), header length.
 *  Null when the buffer ends inside it. */
function readHeader(buf, pos) {
  if (pos >= buf.length) return null;
  const first = buf[pos];
  let idLength = 1;
  while (idLength <= 4 && !(first & (0x80 >> (idLength - 1)))) idLength++;
  if (idLength > 4) throw new Unsupported('bad id');
  if (pos + idLength >= buf.length) return null;
  let id = 0;
  for (let i = 0; i < idLength; i++) id = id * 256 + buf[pos + i];
  const sizeAt = pos + idLength;
  const s0 = buf[sizeAt];
  let sizeLength = 1;
  while (sizeLength <= 8 && !(s0 & (0x80 >> (sizeLength - 1)))) sizeLength++;
  if (sizeLength > 8) throw new Unsupported('bad size');
  if (sizeAt + sizeLength > buf.length) return null;
  let size = s0 & (0xff >> sizeLength);
  let allOnes = size === (0xff >> sizeLength);
  for (let i = 1; i < sizeLength; i++) {
    const b = buf[sizeAt + i];
    if (b !== 0xff) allOnes = false;
    size = size * 256 + b;
  }
  return { id, size: allOnes ? -1 : size, headerLength: idLength + sizeLength };
}

function readUint(buf, pos, length) {
  let value = 0;
  for (let i = 0; i < length; i++) value = value * 256 + buf[pos + i];
  return value;
}

function readFloat(buf, pos, length) {
  const view = new DataView(buf.buffer, buf.byteOffset + pos, length);
  return length === 4 ? view.getFloat32(0) : view.getFloat64(0);
}

function readString(buf, pos, length) {
  let s = '';
  for (let i = 0; i < length && buf[pos + i]; i++) s += String.fromCharCode(buf[pos + i]);
  return s;
}

/** Calls {@code visit(id, start, size)} for each child of the master element whose data is
 *  buf[start, end). Children are descended into when {@code descend} says so. */
function walk(buf, start, end, visit, descend = () => false) {
  let pos = start;
  while (pos < end) {
    const h = readHeader(buf, pos);
    if (!h) break;
    const dataStart = pos + h.headerLength;
    const size = h.size < 0 ? end - dataStart : Math.min(h.size, end - dataStart);
    visit(h.id, dataStart, size);
    if (descend(h.id)) walk(buf, dataStart, dataStart + size, visit, descend);
    pos = dataStart + size;
  }
}

// ---- The file: header, tracks, cues, then frames -------------------------------------------------

const CHUNK = 1 << 20;

export class MkvFile {
  constructor(source) {
    this.source = source;
    this.timestampScale = 1000000;
    this.duration = 0;
    this.tracks = [];
    this.cues = [];
    this.segmentStart = 0;
    this.firstCluster = -1;
  }

  /** Reads the header, the tracks and the cues. Throws {@link Unsupported} for anything that is not a
   *  Matroska file this can repackage. */
  /** Bytes [start, start+length) of the file, from what was read at the start when it holds them. */
  async readAt(start, length) {
    const head = this.head;
    if (head && start + length <= head.length) return head.subarray(start, start + length);
    return this.source.read(start, length);
  }

  async open() {
    this.head = await this.source.read(0, 256 * 1024);
    const head = this.head;
    if (head.length < 16 || readUint(head, 0, 4) !== ID.EBML) throw new Unsupported('not matroska');
    const ebml = readHeader(head, 0);
    let pos = ebml.headerLength + ebml.size;
    const segment = readHeader(head, pos);
    if (!segment || segment.id !== ID.Segment) throw new Unsupported('no segment');
    this.segmentStart = pos + segment.headerLength;
    pos = this.segmentStart;
    const seek = {};
    // The top-level elements before the first cluster: usually SeekHead, Info and Tracks; big ones
    // (attachments, chapters) are stepped over by their size without being read.
    for (let guard = 0; guard < 64; guard++) {
      const peek = await this.readAt(pos, 16);
      const h = readHeader(peek, 0);
      if (!h) break;
      if (h.id === ID.Cluster) {
        this.firstCluster = pos;
        break;
      }
      if (h.size < 0) throw new Unsupported('unknown size');
      const dataStart = pos + h.headerLength;
      const wantedIds = [ID.SeekHead, ID.Info, ID.Tracks, ID.Cues];
      if (wantedIds.includes(h.id) && h.size < 8 * 1024 * 1024) {
        const data = await this.readAt(dataStart, h.size);
        if (h.id === ID.SeekHead) this.readSeekHead(data, 0, data.length, seek);
        else if (h.id === ID.Info) this.readInfo(data, 0, data.length);
        else if (h.id === ID.Tracks) this.readTracks(data, 0, data.length);
        else this.readCues(data, 0, data.length);
      }
      pos = dataStart + h.size;
    }
    if (!this.tracks.length && seek[ID.Tracks] != null) {
      const at = this.segmentStart + seek[ID.Tracks];
      const h = readHeader(await this.readAt(at, 16), 0);
      if (h && h.id === ID.Tracks) {
        const data = await this.readAt(at + h.headerLength, h.size);
        this.readTracks(data, 0, data.length);
      }
    }
    if (!this.tracks.length) throw new Unsupported('no tracks');
    if (!this.cues.length && seek[ID.Cues] != null) {
      const at = this.segmentStart + seek[ID.Cues];
      const h = readHeader(await this.readAt(at, 16), 0);
      if (h && h.id === ID.Cues && h.size > 0 && h.size < 32 * 1024 * 1024) {
        const data = await this.readAt(at + h.headerLength, h.size);
        this.readCues(data, 0, data.length);
      }
    }
    if (this.firstCluster < 0) throw new Unsupported('no clusters');
    this.head = null;
    return this;
  }

  readSeekHead(buf, start, end, seek) {
    walk(buf, start, end, (id, s, n) => {
      if (id !== ID.Seek) return;
      let target = 0;
      let position = -1;
      walk(buf, s, s + n, (cid, cs, cn) => {
        if (cid === ID.SeekID) target = readUint(buf, cs, cn);
        else if (cid === ID.SeekPosition) position = readUint(buf, cs, cn);
      });
      if (position >= 0 && seek[target] == null) seek[target] = position;
    });
  }

  readInfo(buf, start, end) {
    walk(buf, start, end, (id, s, n) => {
      if (id === ID.TimestampScale) this.timestampScale = readUint(buf, s, n);
      else if (id === ID.Duration) this.duration = readFloat(buf, s, n);
    });
  }

  readTracks(buf, start, end) {
    walk(buf, start, end, (id, s, n) => {
      if (id !== ID.TrackEntry) return;
      const t = { number: 0, type: 0, codec: '', priv: null, defaultDuration: 0, isDefault: true,
        enabled: true, language: 'eng', name: '', width: 0, height: 0, rate: 0, channels: 1,
        bitDepth: 0, codecDelay: 0, strip: null, compressed: false, encrypted: false, dvcc: null };
      walk(buf, s, s + n, (tid, ts, tn) => {
        switch (tid) {
          case ID.TrackNumber: t.number = readUint(buf, ts, tn); break;
          case ID.TrackType: t.type = readUint(buf, ts, tn); break;
          case ID.CodecID: t.codec = readString(buf, ts, tn); break;
          case ID.CodecPrivate: t.priv = buf.slice(ts, ts + tn); break;
          case ID.DefaultDuration: t.defaultDuration = readUint(buf, ts, tn); break;
          case ID.FlagDefault: t.isDefault = readUint(buf, ts, tn) !== 0; break;
          case ID.FlagEnabled: t.enabled = readUint(buf, ts, tn) !== 0; break;
          case ID.Language: t.language = readString(buf, ts, tn); break;
          case ID.Name: t.name = new TextDecoder().decode(buf.subarray(ts, ts + tn)); break;
          case ID.CodecDelay: t.codecDelay = readUint(buf, ts, tn); break;
          case ID.PixelWidth: t.width = readUint(buf, ts, tn); break;
          case ID.PixelHeight: t.height = readUint(buf, ts, tn); break;
          case ID.SamplingFrequency: t.rate = readFloat(buf, ts, tn); break;
          case ID.OutputSamplingFrequency: t.outRate = readFloat(buf, ts, tn); break;
          case ID.Channels: t.channels = readUint(buf, ts, tn); break;
          case ID.BitDepth: t.bitDepth = readUint(buf, ts, tn); break;
          case ID.ContentCompAlgo: if (readUint(buf, ts, tn) !== 3) t.compressed = true; else t.stripAlgo = true; break;
          case ID.ContentCompSettings: t.strip = buf.slice(ts, ts + tn); break;
          case ID.ContentEncryption: t.encrypted = true; break;
          case ID.BlockAddIDType: t.addType = readUint(buf, ts, tn); break;
          case ID.BlockAddIDExtraData: t.addData = buf.slice(ts, ts + tn); break;
          default: break;
        }
      }, (cid) => MASTER.has(cid));
      // A compression entry without an algorithm element means zlib (algorithm 0).
      if (t.strip && !t.stripAlgo) t.compressed = true;
      // Dolby Vision configuration ('dvcC' / 'dvvC' block addition mapping).
      if ((t.addType === 0x64766343 || t.addType === 0x64767643) && t.addData) t.dvcc = t.addData;
      this.tracks.push(t);
    });
  }

  readCues(buf, start, end) {
    walk(buf, start, end, (id, s, n) => {
      if (id !== ID.CuePoint) return;
      let time = -1;
      let position = -1;
      let track = 0;
      walk(buf, s, s + n, (cid, cs, cn) => {
        if (cid === ID.CueTime) time = readUint(buf, cs, cn);
        else if (cid === ID.CueTrack && !track) track = readUint(buf, cs, cn);
        else if (cid === ID.CueClusterPosition && position < 0) position = readUint(buf, cs, cn);
      }, (cid) => cid === ID.CueTrackPositions);
      if (time >= 0 && position >= 0) this.cues.push({ time, position: this.segmentStart + position, track });
    });
    this.cues.sort((a, b) => a.time - b.time);
  }

  /** Seconds per tick of the file's own timestamps. */
  get tick() {
    return this.timestampScale / 1e9;
  }

  /** Where to start reading to play from {@code seconds}: the last cluster that starts at or before
   *  it (for the video track when the cues say). */
  clusterFor(seconds, videoTrack) {
    const ticks = seconds / this.tick;
    let best = this.firstCluster;
    for (const cue of this.cues) {
      if (videoTrack && cue.track && cue.track !== videoTrack) continue;
      if (cue.time <= ticks) best = cue.position;
      else break;
    }
    return best;
  }

  /** Reads blocks from {@code at.pos} on (a cluster, or where an earlier read stopped), calling
   *  {@code onBlock} for each block of the wanted tracks. {@code shouldStop()} is asked between reads;
   *  the promise settles with 'end' or 'stopped', and {@code at} then says where to carry on. */
  async readBlocks(at, wanted, onBlock, shouldStop, chunk = CHUNK) {
    let buf = new Uint8Array(0);
    let bufStart = at.pos;
    let pos = at.pos;
    let clusterTime = at.clusterTime || 0;
    let eof = false;
    const stop = (why) => {
      at.pos = pos;
      at.clusterTime = clusterTime;
      return why;
    };
    const ensure = async (n) => {
      while (pos - bufStart + n > buf.length && !eof) {
        if (shouldStop()) return false;
        const keepFrom = pos - bufStart;
        const more = await this.source.read(bufStart + buf.length, chunk);
        if (!more.length) {
          eof = true;
          break;
        }
        buf = concat(buf.subarray(keepFrom), more);
        bufStart = pos;
      }
      return pos - bufStart + n <= buf.length;
    };
    for (;;) {
      if (shouldStop()) return stop('stopped');
      if (!(await ensure(12))) {
        if (eof && pos - bufStart >= buf.length) return stop('end');
        if (shouldStop()) return stop('stopped');
        if (!(await ensure(2))) return stop('end');
      }
      const h = readHeader(buf, pos - bufStart);
      if (!h) return stop('end');
      const dataStart = pos + h.headerLength;
      if (h.id === ID.Cluster) {
        // Descended into rather than read whole: a cluster can be megabytes.
        pos = dataStart;
        continue;
      }
      if (h.id === ID.Segment) {
        pos = dataStart;
        continue;
      }
      if (h.id === ID.BlockGroup) {
        // Descend: the Block inside is read below; whether it is a keyframe is decided by the absence
        // of a ReferenceBlock, which comes after it.
        if (!(await ensure(h.headerLength + h.size))) return stop(shouldStop() ? 'stopped' : 'end');
        const base = pos - bufStart + h.headerLength;
        let block = null;
        let reference = false;
        let duration = -1;
        walk(buf, base, base + h.size, (cid, cs, cn) => {
          if (cid === ID.Block) block = [cs, cn];
          else if (cid === ID.ReferenceBlock) reference = true;
          else if (cid === ID.BlockDuration) duration = readUint(buf, cs, cn);
        });
        if (block) this.block(buf, block[0], block[1], clusterTime, !reference, duration, wanted, onBlock);
        pos = dataStart + h.size;
        continue;
      }
      if (h.id === ID.SimpleBlock || h.id === ID.Timestamp) {
        if (!(await ensure(h.headerLength + h.size))) return stop(shouldStop() ? 'stopped' : 'end');
        const s = pos - bufStart + h.headerLength;
        if (h.id === ID.Timestamp) clusterTime = readUint(buf, s, h.size);
        else this.block(buf, s, h.size, clusterTime, null, -1, wanted, onBlock);
        pos = dataStart + h.size;
        continue;
      }
      if (h.size < 0) return stop('end');
      // Anything else (cues, tags, void, CRC) is skipped without reading it.
      pos = dataStart + h.size;
    }
  }

  /** One (Simple)Block: its track, time, whether it is a keyframe and its frames (laced or not). */
  block(buf, start, size, clusterTime, keyframe, duration, wanted, onBlock) {
    const tv = readVint(buf, start);
    const track = tv.value;
    const at = start + tv.length;
    const t = wanted.get(track);
    if (!t) return;
    const relative = ((buf[at] << 24) >> 16) | buf[at + 1];
    const flags = buf[at + 2];
    const key = keyframe != null ? keyframe : !!(flags & 0x80);
    const lacing = (flags >> 1) & 3;
    let p = at + 3;
    const end = start + size;
    const frames = [];
    if (!lacing) {
      frames.push(buf.slice(p, end));
    } else {
      const count = buf[p++] + 1;
      const sizes = [];
      if (lacing === 1) {
        // Xiph lacing: each size as a run of 255s plus a remainder.
        for (let i = 0; i < count - 1; i++) {
          let s = 0;
          let b;
          do { b = buf[p++]; s += b; } while (b === 255);
          sizes.push(s);
        }
      } else if (lacing === 3) {
        // EBML lacing: the first size, then signed differences.
        const first = readVint(buf, p);
        p += first.length;
        sizes.push(first.value);
        for (let i = 1; i < count - 1; i++) {
          const d = readVint(buf, p);
          p += d.length;
          const bias = 2 ** (7 * d.length - 1) - 1;
          sizes.push(sizes[i - 1] + (d.value - bias));
        }
      } else {
        const each = Math.floor((end - p) / count);
        for (let i = 0; i < count - 1; i++) sizes.push(each);
      }
      let used = 0;
      for (const s of sizes) used += s;
      sizes.push(end - p - used);
      for (const s of sizes) {
        frames.push(buf.slice(p, p + s));
        p += s;
      }
    }
    if (t.strip) {
      for (let i = 0; i < frames.length; i++) frames[i] = concat(t.strip, frames[i]);
    }
    onBlock(t, clusterTime + relative, key, frames, duration);
  }
}

function readVint(buf, pos) {
  const first = buf[pos];
  let length = 1;
  while (length <= 8 && !(first & (0x80 >> (length - 1)))) length++;
  let value = first & (0xff >> length);
  for (let i = 1; i < length; i++) value = value * 256 + buf[pos + i];
  return { value, length };
}

function concat(a, b) {
  const out = new Uint8Array(a.length + b.length);
  out.set(a, 0);
  out.set(b, a.length);
  return out;
}

// ---- Codecs: what each track becomes in MP4, and its codec string --------------------------------

function hex2(n) {
  return n.toString(16).padStart(2, '0');
}

/** What a video track becomes, or null when it cannot. */
function videoCodec(t) {
  if (t.codec === 'V_MPEG4/ISO/AVC' && t.priv && t.priv.length > 4) {
    return { box: 'avc1', config: box('avcC', t.priv),
      codec: `avc1.${hex2(t.priv[1])}${hex2(t.priv[2])}${hex2(t.priv[3])}` };
  }
  if (t.codec === 'V_MPEGH/ISO/HEVC' && t.priv && t.priv.length > 22) {
    const hvcc = box('hvcC', t.priv);
    const codec = hevcCodecString(t.priv);
    if (t.dvcc && t.dvcc.length >= 4) {
      const profile = t.dvcc[2] >> 1;
      const level = ((t.dvcc[2] & 1) << 5) | (t.dvcc[3] >> 3);
      const dv = { profile, level, dvcc: box(t.addType === 0x64767643 ? 'dvvC' : 'dvcC', t.dvcc),
        codec: `dvh1.${String(profile).padStart(2, '0')}.${String(level).padStart(2, '0')}` };
      return { box: 'hvc1', config: hvcc, codec, dv };
    }
    return { box: 'hvc1', config: hvcc, codec };
  }
  if (t.codec === 'V_AV1' && t.priv && t.priv.length >= 4) {
    const p = t.priv;
    const profile = p[1] >> 5;
    const level = p[1] & 31;
    const tier = p[2] >> 7 ? 'H' : 'M';
    const depth = (p[2] >> 6) & 1 ? ((p[2] >> 5) & 1 ? 12 : 10) : 8;
    return { box: 'av01', config: box('av1C', p),
      codec: `av01.${profile}.${String(level).padStart(2, '0')}${tier}.${String(depth).padStart(2, '0')}` };
  }
  return null;
}

/** RFC 6381 codec string for HEVC, from the hvcC record. */
function hevcCodecString(p) {
  const space = p[1] >> 6;
  const tier = (p[1] >> 5) & 1;
  const profile = p[1] & 31;
  let compat = ((p[2] << 24) | (p[3] << 16) | (p[4] << 8) | p[5]) >>> 0;
  let reversed = 0;
  for (let i = 0; i < 32; i++) {
    reversed = (reversed << 1) | (compat & 1);
    compat >>>= 1;
  }
  const constraints = [];
  for (let i = 6; i < 12; i++) constraints.push(p[i]);
  while (constraints.length && constraints[constraints.length - 1] === 0) constraints.pop();
  let s = `hvc1.${['', 'A', 'B', 'C'][space]}${profile}.${(reversed >>> 0).toString(16).toUpperCase()}.${tier ? 'H' : 'L'}${p[12]}`;
  for (const c of constraints) s += `.${c.toString(16).toUpperCase()}`;
  return s;
}

/** What an audio track becomes, from its first frame where the codec needs it, or null. */
function audioCodec(t, frame) {
  const rate = Math.round(t.outRate || t.rate || 48000);
  if (t.codec.startsWith('A_AAC')) {
    let asc = t.priv;
    if (!asc || asc.length < 2) asc = aacConfig(t.codec, rate, t.channels);
    const aot = asc[0] >> 3;
    const sbr = t.outRate && t.outRate > t.rate;
    return { box: 'mp4a', config: esds(0x40, asc), codec: `mp4a.40.${aot === 31 ? 2 : aot}`,
      rate: sbr ? Math.round(t.outRate) : rate, channels: t.channels, frameSamples: sbr ? 2048 : 1024 };
  }
  if (t.codec === 'A_MPEG/L3') {
    return { box: 'mp4a', config: esds(0x6b, null), codec: 'mp4a.6B', rate, channels: t.channels,
      frameSamples: rate < 32000 ? 576 : 1152 };
  }
  if (t.codec === 'A_AC3' && frame) {
    const info = ac3Info(frame);
    if (!info) return null;
    return { box: 'ac-3', config: box('dac3', info.dac3), codec: 'ac-3', rate: info.rate,
      channels: Math.min(2, t.channels), frameSamples: 1536 };
  }
  if (t.codec === 'A_EAC3' && frame) {
    const info = eac3Info(frame);
    if (!info) return null;
    return { box: 'ec-3', config: box('dec3', info.dec3), codec: 'ec-3', rate: info.rate,
      channels: Math.min(2, t.channels), frameSamples: info.samples };
  }
  if (t.codec === 'A_OPUS' && t.priv && t.priv.length >= 19) {
    return { box: 'Opus', config: dOps(t.priv), codec: 'opus', rate: 48000, channels: t.channels,
      frameSamples: 960, opus: true };
  }
  return null;
}

/** Names for the audio a browser can never play, for the viewer. */
export function audioName(codec) {
  if (codec.startsWith('A_DTS')) return 'DTS';
  if (codec.startsWith('A_TRUEHD')) return 'Dolby TrueHD';
  if (codec.startsWith('A_FLAC')) return 'FLAC';
  if (codec.startsWith('A_VORBIS')) return 'Vorbis';
  if (codec.startsWith('A_PCM')) return 'PCM';
  if (codec === 'A_AC3') return 'Dolby Digital';
  if (codec === 'A_EAC3') return 'Dolby Digital Plus';
  if (codec.startsWith('A_AAC')) return 'AAC';
  if (codec === 'A_OPUS') return 'Opus';
  if (codec === 'A_MPEG/L3') return 'MP3';
  return codec.replace(/^A_/, '');
}

function aacConfig(codec, rate, channels) {
  const rates = [96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350];
  let index = rates.indexOf(rate);
  if (index < 0) index = 3;
  const aot = /SBR/.test(codec) ? 5 : /LTP/.test(codec) ? 4 : /MAIN/.test(codec) ? 1 : 2;
  return new Uint8Array([(aot << 3) | (index >> 1), ((index & 1) << 7) | (channels << 3)]);
}

function ac3Info(f) {
  if (f.length < 7 || f[0] !== 0x0b || f[1] !== 0x77) return null;
  const fscod = f[4] >> 6;
  const frmsizecod = f[4] & 0x3f;
  const bits = new Bits(f, 5);
  const bsid = bits.read(5);
  const bsmod = bits.read(3);
  const acmod = bits.read(3);
  if ((acmod & 1) && acmod !== 1) bits.read(2);
  if (acmod & 4) bits.read(2);
  if (acmod === 2) bits.read(2);
  const lfeon = bits.read(1);
  const bitRateCode = frmsizecod >> 1;
  const dac3 = new Bits();
  dac3.write(fscod, 2); dac3.write(bsid, 5); dac3.write(bsmod, 3); dac3.write(acmod, 3);
  dac3.write(lfeon, 1); dac3.write(bitRateCode, 5); dac3.write(0, 5);
  return { dac3: dac3.bytes(), rate: [48000, 44100, 32000][fscod] || 48000 };
}

function eac3Info(f) {
  // One block may hold the independent substream and dependent ones after it.
  let pos = 0;
  let first = null;
  let depCount = 0;
  let chanLoc = 0;
  let totalBytes = 0;
  while (pos + 6 <= f.length && f[pos] === 0x0b && f[pos + 1] === 0x77) {
    const bits = new Bits(f, pos + 2);
    const strmtyp = bits.read(2);
    bits.read(3);
    const frmsiz = bits.read(11);
    const fscod = bits.read(2);
    let numblkscod = 3;
    let rate;
    if (fscod === 3) {
      rate = [24000, 22050, 16000][bits.read(2)] || 24000;
    } else {
      numblkscod = bits.read(2);
      rate = [48000, 44100, 32000][fscod];
    }
    const acmod = bits.read(3);
    const lfeon = bits.read(1);
    const bsid = bits.read(5);
    const size = (frmsiz + 1) * 2;
    if (strmtyp !== 1 && !first) {
      first = { fscod: fscod === 3 ? 0 : fscod, acmod, lfeon, bsid, rate,
        samples: [1, 2, 3, 6][numblkscod] * 256, size };
    } else if (strmtyp === 1) {
      depCount++;
      // The dependent substream's channel map, when it carries one.
      bits.read(5); // dialnorm
      if (bits.read(1)) bits.read(8); // compre, compr
      if (acmod === 0) { bits.read(5); if (bits.read(1)) bits.read(8); }
      if (bits.read(1)) chanLoc |= (bits.read(16) >> 5) & 0x1ff; // chanmape, chanmap
    }
    totalBytes += size;
    pos += size;
    if (size <= 0) break;
  }
  if (!first) return null;
  const dataRate = Math.round(totalBytes * 8 * first.rate / first.samples / 1000);
  const dec3 = new Bits();
  dec3.write(dataRate, 13); dec3.write(0, 3); // num_ind_sub - 1
  dec3.write(first.fscod, 2); dec3.write(first.bsid, 5); dec3.write(0, 1); dec3.write(0, 1);
  dec3.write(0, 3); // bsmod
  dec3.write(first.acmod, 3); dec3.write(first.lfeon, 1); dec3.write(0, 3);
  dec3.write(depCount, 4);
  if (depCount > 0) dec3.write(chanLoc, 9); else dec3.write(0, 1);
  return { dec3: dec3.bytes(), rate: first.rate, samples: first.samples };
}

class Bits {
  constructor(buf = null, start = 0) {
    this.buf = buf;
    this.bit = start * 8;
    this.out = [];
    this.acc = 0;
    this.n = 0;
  }

  read(count) {
    let v = 0;
    for (let i = 0; i < count; i++) {
      const byte = this.buf[this.bit >> 3] || 0;
      v = (v << 1) | ((byte >> (7 - (this.bit & 7))) & 1);
      this.bit++;
    }
    return v >>> 0;
  }

  write(value, count) {
    for (let i = count - 1; i >= 0; i--) {
      this.acc = (this.acc << 1) | ((value >> i) & 1);
      this.n++;
      if (this.n === 8) {
        this.out.push(this.acc);
        this.acc = 0;
        this.n = 0;
      }
    }
  }

  bytes() {
    if (this.n) this.write(0, 8 - this.n);
    return new Uint8Array(this.out);
  }
}

/** OpusHead (little-endian, as Matroska keeps it) to the MP4 'dOps' box (big-endian). */
function dOps(head) {
  const v = new DataView(head.buffer, head.byteOffset, head.length);
  const channels = head[9];
  const family = head[18];
  const out = [0, channels, ...u16(v.getUint16(10, true)), ...u32(v.getUint32(12, true)),
    ...u16(v.getInt16(16, true) & 0xffff), family];
  if (family !== 0) for (let i = 19; i < head.length; i++) out.push(head[i]);
  return box('dOps', new Uint8Array(out));
}

/** The esds box: an ES descriptor holding the decoder config (and the AAC config when there is one). */
function esds(objectType, specific) {
  const dsi = specific ? descriptor(0x05, specific) : new Uint8Array(0);
  const dcd = descriptor(0x04, concat(new Uint8Array([objectType, 0x15, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0]), dsi));
  const sl = descriptor(0x06, new Uint8Array([2]));
  const es = descriptor(0x03, concat(concat(new Uint8Array([0, 1, 0]), dcd), sl));
  return fullBox('esds', 0, 0, es);
}

function descriptor(tag, body) {
  const n = body.length;
  return concat(new Uint8Array([tag, 0x80 | ((n >> 21) & 0x7f), 0x80 | ((n >> 14) & 0x7f),
    0x80 | ((n >> 7) & 0x7f), n & 0x7f]), body);
}

// ---- MP4 boxes -----------------------------------------------------------------------------------

function u16(n) { return [(n >> 8) & 0xff, n & 0xff]; }
function u32(n) { return [(n >>> 24) & 0xff, (n >> 16) & 0xff, (n >> 8) & 0xff, n & 0xff]; }
function u64(n) {
  const high = Math.floor(n / 4294967296);
  return [...u32(high), ...u32(n >>> 0)];
}

function box(type, ...parts) {
  let size = 8;
  const arrays = parts.map((p) => (p instanceof Uint8Array ? p : new Uint8Array(p)));
  for (const a of arrays) size += a.length;
  const out = new Uint8Array(size);
  out.set(u32(size), 0);
  for (let i = 0; i < 4; i++) out[4 + i] = type.charCodeAt(i);
  let at = 8;
  for (const a of arrays) {
    out.set(a, at);
    at += a.length;
  }
  return out;
}

function fullBox(type, version, flags, ...parts) {
  return box(type, new Uint8Array([version, (flags >> 16) & 0xff, (flags >> 8) & 0xff, flags & 0xff]), ...parts);
}

const IDENTITY = new Uint8Array([...u32(0x10000), ...u32(0), ...u32(0), ...u32(0), ...u32(0x10000), ...u32(0),
  ...u32(0), ...u32(0), ...u32(0x40000000)]);

/** The init segment for one track: ftyp + moov, with mvex so fragments may follow. */
function initSegment(trackId, timescale, kind, codec, track) {
  const ftyp = box('ftyp', [...'iso5'].map((c) => c.charCodeAt(0)), u32(512),
    [...'iso5iso6mp41'].map((c) => c.charCodeAt(0)));
  const mvhd = fullBox('mvhd', 0, 0, u32(0), u32(0), u32(1000), u32(0), u32(0x00010000), u16(0x0100),
    new Uint8Array(10), IDENTITY, new Uint8Array(24), u32(trackId + 1));
  const video = kind === 'video';
  const tkhd = fullBox('tkhd', 0, 3, u32(0), u32(0), u32(trackId), u32(0), u32(0), new Uint8Array(8),
    u16(0), u16(0), u16(video ? 0 : 0x0100), u16(0), IDENTITY,
    u32(video ? track.width << 16 : 0), u32(video ? track.height << 16 : 0));
  const mdhd = fullBox('mdhd', 0, 0, u32(0), u32(0), u32(timescale), u32(0), u16(0x55c4), u16(0));
  const hdlr = fullBox('hdlr', 0, 0, u32(0), [...(video ? 'vide' : 'soun')].map((c) => c.charCodeAt(0)),
    new Uint8Array(12), [...(video ? 'Video' : 'Sound'), '\0'].map((c) => c.charCodeAt(0)));
  const head = video ? fullBox('vmhd', 0, 1, new Uint8Array(8)) : fullBox('smhd', 0, 0, new Uint8Array(4));
  const dinf = box('dinf', fullBox('dref', 0, 0, u32(1), fullBox('url ', 0, 1)));
  let entry;
  if (video) {
    const extra = codec.dv ? [codec.dv.dvcc] : [];
    entry = box(codec.box, new Uint8Array(6), u16(1), new Uint8Array(16),
      u16(track.width), u16(track.height), u32(0x00480000), u32(0x00480000), u32(0), u16(1),
      new Uint8Array(32), u16(0x18), u16(0xffff), codec.config, ...extra);
  } else {
    entry = box(codec.box, new Uint8Array(6), u16(1), new Uint8Array(8), u16(codec.channels || 2), u16(16),
      u32(0), u32((codec.rate & 0xffff) * 65536 >>> 0), codec.config);
  }
  const stsd = fullBox('stsd', 0, 0, u32(1), entry);
  const empty = (type) => fullBox(type, 0, 0, u32(0));
  const stbl = box('stbl', stsd, empty('stts'), empty('stsc'), fullBox('stsz', 0, 0, u32(0), u32(0)), empty('stco'));
  const minf = box('minf', head, dinf, stbl);
  const trak = box('trak', tkhd, box('mdia', mdhd, hdlr, minf));
  const mvex = box('mvex', fullBox('trex', 0, 0, u32(trackId), u32(1), u32(0), u32(0), u32(0)));
  return concat(ftyp, box('moov', mvhd, trak, mvex));
}

let sequence = 0;

/** One fragment: moof + mdat, samples in decode order. */
function fragment(trackId, baseTime, samples, withOffsets) {
  const count = samples.length;
  let flags = 0x000001 | 0x000100 | 0x000200 | 0x000400;
  if (withOffsets) flags |= 0x000800;
  const per = 12 + (withOffsets ? 4 : 0);
  const trunSize = 12 + 8 + count * per;
  const tfhd = fullBox('tfhd', 0, 0x020000, u32(trackId));
  const tfdt = fullBox('tfdt', 1, 0, u64(baseTime));
  const trafSize = 8 + tfhd.length + tfdt.length + trunSize;
  const moofSize = 8 + 16 + trafSize;
  const trun = new Uint8Array(trunSize);
  const v = new DataView(trun.buffer);
  v.setUint32(0, trunSize);
  trun.set([0x74, 0x72, 0x75, 0x6e], 4);
  v.setUint32(8, (withOffsets ? 1 : 0) << 24 | flags);
  v.setUint32(12, count);
  v.setUint32(16, moofSize + 8);
  let at = 20;
  let dataSize = 0;
  for (const s of samples) {
    v.setUint32(at, s.duration); at += 4;
    v.setUint32(at, s.data.length); at += 4;
    v.setUint32(at, s.key ? 0x02000000 : 0x01010000); at += 4;
    if (withOffsets) { v.setInt32(at, s.offset); at += 4; }
    dataSize += s.data.length;
  }
  const moof = box('moof', fullBox('mfhd', 0, 0, u32(++sequence)), box('traf', tfhd, tfdt, trun));
  const mdat = new Uint8Array(8 + dataSize);
  new DataView(mdat.buffer).setUint32(0, 8 + dataSize);
  mdat.set([0x6d, 0x64, 0x61, 0x74], 4);
  let p = 8;
  for (const s of samples) {
    mdat.set(s.data, p);
    p += s.data.length;
  }
  return concat(moof, mdat);
}

// ---- Repackaging: blocks in, MP4 fragments out ---------------------------------------------------

/**
 * Turns a Matroska file into fragmented MP4: one init segment and a run of fragments per track (video
 * and audio kept apart, one SourceBuffer each). Fragments are cut at video keyframes.
 *
 * Video frames arrive in decode order carrying presentation times; MP4 wants decode times and the
 * difference. Decode times are the presentation times sorted (which is what they are, for any stream
 * whose frames are reordered within a group of pictures), shifted earlier by the stream's reordering
 * delay so no frame is shown before it is decoded. Every time on the way out is moved later by that
 * same delay, which keeps all of them positive; {@link #offset} says by how much.
 */
export class Repackager {
  constructor(file, { audioOk = () => true, videoOk = () => true } = {}) {
    this.file = file;
    const enabled = file.tracks.filter((t) => t.enabled && !t.encrypted && !t.compressed);
    this.video = enabled.find((t) => t.type === 1 && videoCodec(t));
    this.videoCodec = this.video ? videoCodec(this.video) : null;
    this.videoNames = file.tracks.filter((t) => t.type === 1).map((t) => t.codec);
    const dv = this.videoCodec && this.videoCodec.dv;
    if (dv && dv.profile === 5) {
      // Profile 5 has no HDR10 base to fall back on: shown as plain HEVC its colours are wrong, so it
      // is Dolby Vision or nothing.
      this.videoCodec.box = 'dvh1';
      this.videoCodec.codec = dv.codec;
      this.videoCodec.dvEntry = true;
    }
    if (this.videoCodec && !videoOk(`video/mp4; codecs="${this.videoCodec.codec}"`)) {
      this.unplayableVideo = this.videoCodec.codec;
    }
    const audios = enabled.filter((t) => t.type === 2);
    // The default track if it can be played, else the first one that can (a film whose main track is
    // TrueHD usually carries a Dolby Digital one beside it).
    const playable = (t) => ['A_AAC', 'A_AC3', 'A_EAC3', 'A_OPUS', 'A_MPEG/L3'].some((c) => t.codec.startsWith(c))
      && audioOk(t);
    this.audio = audios.find((t) => t.isDefault && playable(t)) || audios.find(playable) || null;
    this.unplayableAudio = !this.audio && audios.length ? audioName(audios[0].codec) : null;
    this.audioCodec = null;
    this.timescale = Math.round(1e9 / file.timestampScale);
    this.delay = -1;
    this.pendingVideo = [];
    this.pendingAudio = [];
    this.audioNext = -1;
    this.frameTicks = this.video && this.video.defaultDuration
      ? this.video.defaultDuration / file.timestampScale : 0;
    this.waitKey = true;
  }

  /** The tracks to read blocks for. */
  wanted() {
    const map = new Map();
    if (this.video) map.set(this.video.number, this.video);
    if (this.audio) map.set(this.audio.number, this.audio);
    return map;
  }

  /** Seconds every output time is later than the file's own. */
  get offset() {
    return Math.max(0, this.delay) / this.timescale;
  }

  /** After a jump: forget what was half-gathered. */
  reset() {
    this.pendingVideo = [];
    this.pendingAudio = [];
    this.audioNext = -1;
    this.waitKey = true;
  }

  /**
   * Feeds one block. Returns finished output: {video?: Uint8Array, audio?: Uint8Array, init?: {...}}
   * pieces in the order they must be appended, or an empty list.
   */
  push(track, time, key, frames) {
    const out = [];
    if (track === this.video) {
      if (this.waitKey && !key) return out;
      this.waitKey = false;
      if (key && this.pendingVideo.length) this.flush(out, time);
      this.pendingVideo.push({ pts: time, key, data: frames.length === 1 ? frames[0] : frames.reduce(concat) });
    } else if (track === this.audio) {
      if (!this.audioCodec) {
        this.audioCodec = audioCodec(track, frames[0]);
        if (!this.audioCodec) {
          this.unplayableAudio = audioName(track.codec);
          this.audio = null;
          return out;
        }
      }
      if (this.video && this.waitKey) return out;
      const step = (this.audioCodec.frameSamples / this.audioCodec.rate) * this.timescale;
      frames.forEach((f, i) => {
        this.pendingAudio.push({ pts: time + i * step, data: f });
      });
      if (!this.video && this.pendingAudio.length >= 96) this.flush(out, -1);
    }
    return out;
  }

  /** Writes what is gathered. {@code nextKey} is the next fragment's first video time, or -1. */
  flush(out, nextKey) {
    if (this.pendingVideo.length) {
      const samples = this.pendingVideo;
      this.pendingVideo = [];
      const sorted = samples.map((s) => s.pts).sort((a, b) => a - b);
      if (this.delay < 0) {
        let d = 0;
        for (let i = 0; i < samples.length; i++) d = Math.max(d, sorted[i] - samples[i].pts);
        this.delay = d;
      }
      const delay = this.delay;
      const deltas = [];
      for (let i = 1; i < sorted.length; i++) deltas.push(sorted[i] - sorted[i - 1]);
      const typical = this.frameTicks || (deltas.length ? deltas.sort((a, b) => a - b)[deltas.length >> 1] : 40);
      const dts = sorted;
      const mp4 = samples.map((s, i) => {
        const next = i + 1 < dts.length ? dts[i + 1] : (nextKey > dts[i] ? Math.min(nextKey, dts[i] + typical * 2) : dts[i] + typical);
        return {
          data: s.data,
          key: s.key,
          duration: Math.max(1, Math.round(next - dts[i])),
          offset: Math.max(0, Math.round(s.pts - (dts[i] - delay))),
        };
      });
      // Decode times are the sorted presentation times less the delay; every time is then moved later by
      // the delay, so the decode times come out as the sorted presentation times themselves.
      out.push({ type: 'video', data: fragment(1, Math.round(dts[0]), mp4, true),
        start: (dts[0] + delay) / this.timescale, end: (dts[dts.length - 1] + typical + delay) / this.timescale });
    }
    if (this.pendingAudio.length && this.audioCodec) {
      const samples = this.pendingAudio;
      this.pendingAudio = [];
      const rate = this.audioCodec.rate;
      const frameSamples = this.audioCodec.frameSamples;
      const shift = Math.max(0, this.delay);
      // In the audio's own sample clock, continuous from one fragment to the next unless the file jumps.
      let start = Math.round(((samples[0].pts + shift) / this.timescale) * rate);
      if (this.audioNext >= 0 && Math.abs(start - this.audioNext) < frameSamples * 2) start = this.audioNext;
      const mp4 = samples.map((s) => ({ data: s.data, key: true, duration: this.audioCodec.opus ? opusSamples(s.data) : frameSamples }));
      let total = 0;
      for (const s of mp4) total += s.duration;
      this.audioNext = start + total;
      out.push({ type: 'audio', data: fragment(2, start, mp4, false), start: start / rate, end: (start + total) / rate });
    }
  }

  /** Whatever is left, at the end of the file or before a pause in reading. */
  finish() {
    const out = [];
    this.flush(out, -1);
    return out;
  }

  /** The init segments, once the first frames have said what is needed (the audio config). */
  init() {
    const parts = {};
    if (this.video) parts.video = initSegment(1, this.timescale, 'video', this.videoCodec, this.video);
    if (this.audio && this.audioCodec) parts.audio = initSegment(2, this.audioCodec.rate, 'audio', this.audioCodec, this.audio);
    return parts;
  }

  mimeTypes() {
    const types = {};
    if (this.video) types.video = `video/mp4; codecs="${this.videoCodec.codec}"`;
    if (this.audioCodec) types.audio = `audio/mp4; codecs="${this.audioCodec.codec}"`;
    return types;
  }
}

/** Samples in one Opus packet, from its table of contents byte. */
function opusSamples(packet) {
  if (!packet.length) return 960;
  const toc = packet[0];
  const config = toc >> 3;
  let frame;
  if (config < 12) frame = [480, 960, 1920, 2880][config & 3];
  else if (config < 16) frame = [480, 960][config & 1];
  else frame = [120, 240, 480, 960][config & 3];
  const code = toc & 3;
  const count = code === 0 ? 1 : code === 3 ? (packet[1] & 0x3f) : 2;
  return frame * count;
}

export const internals = { videoCodec, audioCodec, hevcCodecString, ac3Info, eac3Info, initSegment, fragment, readHeader };
