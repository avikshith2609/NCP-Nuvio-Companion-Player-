// Prism Player watch together, web edition: being in a room. A port of the parts of Prism Player's
// TogetherManager and Relay (app/src/main/java/com/brouken/player/together/) a viewer in a browser
// needs: the public relay channel, joining (hello, then the owner's snapshot), following the room,
// the join hold, telling the room about our own stalls, and taking a vacated room over. Same rules,
// same timings, same wire format, so a browser, Prism Player, Just+ Player and LAMPA can share a room.

import { SyncEngine, T, ACT, TICK_MS, SETTLE_MS, wire } from './sync.js';

export const DEFAULT_RELAY = 'wss://itty.ws/c/';
let relayBase = DEFAULT_RELAY;
/** Rooms live on a different relay: only for when everybody in the room uses the same one. */
export function setRelay(url) {
  relayBase = /^wss?:\/\//.test(url || '') ? (url.endsWith('/') ? url : `${url}/`) : DEFAULT_RELAY;
}
const OPTIONS = '?announce=true&list=true';
const BACKOFF_MS = [1000, 2000, 5000];
const BUFFER_ARM_MS = 1000;
const JOIN_TIMEOUT_MS = 6000;
const OWNER_ELECTION_MS = 500;
const HOLD_MAX_MS = 15000;
const HOLD_BUFFER_MS = 6000;
const HOLD_MIN_BUFFER_MS = 2000;
const HOLD_STALL_MS = 3000;

/** The room's channel name, exactly as the apps derive it: "lparty-r-" + sha256(CODE|password). */
export async function channelFor(code, password) {
  const bytes = new TextEncoder().encode(`${code.toUpperCase()}|${password || ''}`);
  const digest = new Uint8Array(await crypto.subtle.digest('SHA-256', bytes));
  let hex = '';
  for (const b of digest) hex += b.toString(16).padStart(2, '0');
  return `lparty-r-${hex.slice(0, 24)}`;
}

export function isCode(text) {
  return typeof text === 'string' && /^[0-9A-Za-z]{6}$/.test(text);
}

/** The room in an invite's {@code room} value: a bare code, or base64 of "CODE" or "CODE:password". */
export function inviteFrom(value) {
  if (!value) return null;
  const raw = value.trim();
  if (isCode(raw)) return { code: raw.toUpperCase(), password: '' };
  let decoded = null;
  for (const v of [raw, raw.replace(/-/g, '+').replace(/_/g, '/')]) {
    try {
      const bin = atob(v);
      decoded = new TextDecoder().decode(Uint8Array.from(bin, (c) => c.charCodeAt(0)));
      break;
    } catch {}
  }
  if (decoded == null) return null;
  const at = decoded.indexOf(':');
  const code = (at < 0 ? decoded : decoded.slice(0, at)).trim();
  if (!isCode(code)) return null;
  return { code: code.toUpperCase(), password: at < 0 ? '' : decoded.slice(at + 1) };
}

export function newPid() {
  const bytes = crypto.getRandomValues(new Uint8Array(4));
  return Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
}


/** The relay connection: reconnects by itself, unwraps the relay's envelope. */
class Relay {
  constructor(channel, alias, listener) {
    this.url = relayBase + channel + OPTIONS + (alias ? `&as=${encodeURIComponent(alias)}` : '');
    this.listener = listener;
    this.closed = false;
    this.attempt = 0;
    this.uid = '';
    this.members = new Set();
    this.generation = 0;
  }

  open() {
    if (this.closed || this.socket) return;
    const generation = ++this.generation;
    const socket = new WebSocket(this.url);
    this.socket = socket;
    const spent = () => this.closed || generation !== this.generation;
    socket.onopen = () => {
      if (spent()) return;
      this.attempt = 0;
      this.listener.onConnected(true);
    };
    socket.onmessage = (event) => {
      if (spent()) return;
      let envelope;
      try {
        envelope = JSON.parse(event.data);
      } catch {
        return;
      }
      if (envelope.type === 'join') {
        if (envelope.self) {
          this.uid = envelope.uid || '';
          this.members = new Set([this.uid]);
          for (const u of envelope.users || []) if (u && u.uid) this.members.add(u.uid);
          this.listener.onReady(envelope.total || 1);
        } else {
          if (envelope.uid) this.members.add(envelope.uid);
          this.listener.onPeers(envelope.total || 1);
        }
        return;
      }
      if (envelope.type === 'leave') {
        this.members.delete(envelope.uid);
        this.listener.onLeave(envelope.uid, envelope.alias || '', envelope.total || 1);
        return;
      }
      const body = envelope.message;
      if (body && typeof body === 'object' && body.t) this.listener.onFrame(body, envelope.uid || '');
    };
    const down = () => {
      this.uid = '';
      this.members.clear();
      if (spent()) return;
      this.listener.onConnected(false);
      this.socket = null;
      const delay = BACKOFF_MS[Math.min(this.attempt, BACKOFF_MS.length - 1)];
      this.attempt++;
      setTimeout(() => this.open(), delay);
    };
    socket.onclose = down;
    socket.onerror = () => {};
  }

  close() {
    this.closed = true;
    const s = this.socket;
    this.socket = null;
    if (s) try { s.close(1000); } catch {}
  }

  send(frame) {
    const s = this.socket;
    if (!s || !frame || s.readyState !== 1) return;
    try { s.send(JSON.stringify(frame)); } catch {}
  }

  memberUids() {
    return [...this.members].sort();
  }
}

/**
 * Being in one room. {@code host} is the page: it plays what the room plays and answers questions
 * about the player (see app.js).
 */
export class Room {
  constructor(host) {
    this.host = host;
    this.pid = newPid();
    this.engine = new SyncEngine();
    this.nicks = new Map();
    this.pidByUid = new Map();
    this.helloSeenAt = new Map();
    this.peers = 1;
    this.connected = false;
    this.everConnected = false;
    this.waitingForNick = null;
    this.bufferingSince = 0;
    this.hold = null;
  }

  async join(code, password, nick) {
    this.code = code.toUpperCase();
    this.nick = nick;
    this.roomName = '';
    this.session = null;
    this.card = null;
    this.owner = null;
    this.joining = true;
    this.mediaApplied = false;
    this.engine = new SyncEngine();
    this.engine.bind(this.pid, nick);
    this.relay = new Relay(await channelFor(code, password), nick, this);
    this.relay.open();
    this.running = true;
    this.ticker = setInterval(() => this.tick(), TICK_MS);
    this.host.onChanged();
  }

  leave() {
    if (this.running && this.engine.trimmed()) this.host.applySpeed(this.engine.userSpeed);
    this.running = false;
    clearInterval(this.ticker);
    clearTimeout(this.joinTimer);
    clearTimeout(this.electionTimer);
    this.clearHold();
    if (this.relay) {
      this.relay.send(wire.named(T.BYE, this.pid, this.nick));
      this.relay.close();
      this.relay = null;
    }
    this.host.onChanged();
  }

  isOwner() {
    return this.owner === this.pid;
  }

  assignOwner(pid) {
    this.owner = pid;
    this.engine.setOwner(pid);
  }

  roomPositionMs() {
    return this.engine.roomPositionMs(performance.now());
  }

  send(frame) {
    if (frame && this.relay) this.relay.send(frame);
  }

  // ---- The relay's events

  onConnected(up) {
    this.connected = up;
    if (up) this.everConnected = true;
    this.host.onChanged();
  }

  onReady(total) {
    this.peers = total;
    this.connected = true;
    this.everConnected = true;
    if (this.joining) {
      if (total <= 1) {
        // Nobody on the channel: no room behind this code (or it needs a password).
        this.joining = false;
        this.leave();
        this.host.onJoinFailed('no-room');
        return;
      }
      this.send(wire.named(T.HELLO, this.pid, this.nick));
      clearTimeout(this.joinTimer);
      this.joinTimer = setTimeout(() => {
        if (!this.joining) return;
        this.joining = false;
        this.leave();
        this.host.onJoinFailed('no-answer');
      }, JOIN_TIMEOUT_MS);
    } else {
      // Back after a drop: introduce ourselves again, and an owner re-offers its snapshot.
      this.send(wire.named(T.HELLO, this.pid, this.nick));
      this.answerNewcomer();
    }
    this.host.onChanged();
  }

  onPeers(total) {
    this.peers = total;
    this.host.onChanged();
  }

  onLeave(uid, alias, total) {
    this.peers = total;
    const pid = this.pidByUid.get(uid);
    this.pidByUid.delete(uid);
    this.engine.forget(pid);
    if (pid) this.helloSeenAt.delete(pid);
    const who = alias || (pid && this.nicks.get(pid)) || '';
    if (pid) this.nicks.delete(pid);
    this.host.onAction(who, ACT.LEFT);
    this.host.onChanged();
    if (pid && pid === this.owner) {
      clearTimeout(this.electionTimer);
      this.electionTimer = setTimeout(() => this.electOwner(), OWNER_ELECTION_MS);
    }
  }

  onFrame(frame, senderUid) {
    if (!this.relay) return;
    const type = frame.t;
    const framePid = frame.u || '';
    if (frame.n) this.nicks.set(framePid, frame.n);
    if (senderUid && framePid) this.pidByUid.set(senderUid, framePid);
    const now = performance.now();

    switch (type) {
      case T.HELLO: {
        this.send(wire.named(T.ME, this.pid, this.nick));
        this.answerNewcomer();
        this.helloSeenAt.set(framePid, now);
        return;
      }
      case T.HOLD:
        if (this.owner == null || framePid === this.owner) this.applyHold(wire.positionMs(frame));
        return;
      case T.READY:
        return;
      case T.GO:
        if (this.owner == null || framePid === this.owner) this.releaseHold(wire.positionMs(frame), wire.goPlaying(frame));
        return;
      case T.SESSION:
        this.applyMedia(frame.ses && typeof frame.ses === 'object' ? frame.ses : null);
        return;
      case T.STATE: {
        if (this.owner == null) this.assignOwner(frame.own || null);
        if (!this.roomName) this.roomName = frame.rn || '';
        this.card = { url: frame.url, title: frame.ti || '', poster: frame.po || '', tmdb: frame.tm || 0,
          source: frame.src || '', type: frame.ty || 'movie' };
        // Where the room is, worth having before the first heartbeat. Only while nothing better is
        // known: a snapshot answering somebody else's arrival must not re-anchor us.
        if (this.joining || this.engine.roomPositionMs(now) < 0) {
          this.engine.seed(wire.positionMs(frame), wire.playing(frame), now);
        }
        if (!this.mediaApplied) this.applyMedia(thinSession(frame.url, frame.ti, frame.po));
        return;
      }
      case T.URL: {
        if (!framePid || framePid !== this.owner) return;
        const candidate = thinSession(frame.url, frame.ti, null);
        if (!candidate) return;
        if (candidate.uri === this.host.playingUri()) {
          this.engine.mediaConfirmed();
        } else {
          this.stepped(true);
          this.mediaApplied = false;
        }
        this.card = { ...(this.card || {}), url: frame.url, title: frame.ti || '' };
        this.applyMedia(candidate);
        return;
      }
      case T.HOST:
        this.assignOwner(framePid);
        this.host.onChanged();
        return;
      case T.BYE:
      case T.ME:
        return;
      default: {
        const act = this.engine.onFrame(frame, now);
        if (act) this.host.onAction(frame.n || this.nicks.get(framePid) || '', act);
      }
    }
  }

  /** The owner's answer to a newcomer: the full launch payload, then the snapshot. */
  answerNewcomer() {
    if (!this.isOwner() || !this.session) return;
    this.send({ t: T.SESSION, u: this.pid, ses: this.session });
    const card = this.card || (this.session.uri ? { url: this.session.uri, title: sessionTitle(this.session) } : null);
    const pos = this.host.ready() ? this.host.positionMs() : this.engine.position();
    this.send(wire.state(this.pid, this.roomName, this.owner, card, this.engine.playing(), pos));
  }

  /** The lowest relay id takes a vacated room over: the same arithmetic on every client. */
  electOwner() {
    if (!this.relay || this.joining || this.ownerPresent()) return;
    const uids = this.relay.memberUids();
    if (!uids.length || uids[0] !== this.relay.uid) return;
    this.assignOwner(this.pid);
    this.send(wire.named(T.HOST, this.pid, this.nick));
    this.host.onChanged();
  }

  ownerPresent() {
    if (!this.owner) return false;
    if (this.owner === this.pid) return true;
    for (const uid of this.relay.memberUids()) if (this.pidByUid.get(uid) === this.owner) return true;
    return false;
  }

  stepped(confirmed) {
    const now = performance.now();
    this.engine.mediaChanged(confirmed, now);
    this.engine.reprime();
    this.engine.settle(now + SETTLE_MS);
  }

  applyMedia(candidate) {
    if (!candidate || !candidate.uri) return;
    this.session = candidate;
    if (this.joining) {
      this.joining = false;
      clearTimeout(this.joinTimer);
    }
    if (!this.mediaApplied) {
      this.mediaApplied = true;
      this.engine.settle(performance.now() + SETTLE_MS);
      this.host.openSession(candidate);
    }
    this.host.onChanged();
  }

  // ---- The ticker

  tick() {
    const now = performance.now();
    if (!this.relay || this.joining || !this.host.ready()) {
      this.engine.reprime();
      this.engine.settle(now + SETTLE_MS);
      this.setWaiting(null);
      return;
    }
    if (this.hold) {
      this.engine.reprime();
      this.engine.settle(now + SETTLE_MS);
      this.setWaiting(null);
      if (!this.hold.readySent && this.bufferReady()) {
        this.hold.readySent = true;
        this.send({ t: T.READY, u: this.pid });
      }
      return;
    }
    const buffering = this.host.buffering();
    if (buffering) {
      if (!this.bufferingSince) this.bufferingSince = now;
      else if (now - this.bufferingSince > BUFFER_ARM_MS) this.send(this.engine.localBufferingFrame(true));
    } else {
      this.bufferingSince = 0;
      this.send(this.engine.localBufferingFrame(false));
    }
    this.engine.setBuffering(buffering);
    this.engine.setEnded(this.host.ended());
    this.engine.setDuration(this.host.durationMs());
    const action = this.engine.tick(now, this.host.positionMs(), this.host.playWhenReady(), this.host.speed());
    for (const frame of action.out) this.send(frame);
    if (action.seekToMs >= 0) this.host.applySeek(action.seekToMs);
    if (action.play != null) this.host.applyPlay(action.play);
    if (action.speed != null) this.host.applySpeed(action.speed);
    this.setWaiting(action.waitingFor);
  }

  setWaiting(nick) {
    if (nick !== this.waitingForNick) {
      this.waitingForNick = nick;
      this.host.onChanged();
    }
  }

  // ---- The join hold: the owner stops the room for a newcomer; we fill a buffer and say so

  applyHold(positionMs) {
    if (!this.hold) this.hold = { wasPlaying: this.host.playWhenReady() };
    this.hold.position = positionMs;
    this.hold.readySent = false;
    this.hold.seen = -1;
    this.hold.seenAt = performance.now();
    this.host.applyPlay(false);
    if (Math.abs(this.host.positionMs() - positionMs) > 1000) this.host.applySeek(positionMs);
    this.host.onChanged();
    clearTimeout(this.holdTimer);
    this.holdTimer = setTimeout(() => {
      if (this.hold) this.releaseHold(this.hold.position, this.hold.wasPlaying);
    }, HOLD_MAX_MS + OWNER_ELECTION_MS * 4);
  }

  releaseHold(positionMs, play) {
    if (!this.hold) return;
    this.clearHold();
    if (Math.abs(this.host.positionMs() - positionMs) > 500) this.host.applySeek(positionMs);
    this.host.applyPlay(play);
    const now = performance.now();
    this.engine.seed(positionMs, play, now);
    this.engine.reprime();
    this.engine.settle(now + SETTLE_MS);
    this.host.onChanged();
  }

  clearHold() {
    this.hold = null;
    clearTimeout(this.holdTimer);
  }

  bufferReady() {
    const ahead = this.host.bufferedAheadMs();
    const now = performance.now();
    if (ahead > this.hold.seen + 250) {
      this.hold.seen = ahead;
      this.hold.seenAt = now;
    }
    if (ahead >= HOLD_BUFFER_MS || this.host.bufferFull()) return true;
    return ahead >= HOLD_MIN_BUFFER_MS && now - this.hold.seenAt > HOLD_STALL_MS;
  }
}

/** All a LAMPA peer tells us about media: an address, a name, maybe a poster. */
function thinSession(url, title, poster) {
  if (!url) return null;
  const s = { uri: url };
  if (title) s.title = title;
  if (poster) s.poster = poster;
  return s;
}

/** A value from the launch payload's extras, which Prism Player tags with their types. */
export function extra(session, key) {
  const e = session && session.extras && session.extras[key];
  if (e == null) return undefined;
  return typeof e === 'object' && 'v' in e ? e.v : e;
}

export function sessionTitle(session) {
  return (session && (session.title || extra(session, 'title'))) || '';
}
