// Prism Player watch together, web edition: keeping this page's <video> in step with the room.
//
// A straight port of Prism Player's SyncEngine (app/src/main/java/com/brouken/player/together/
// SyncEngine.java) and the wire format beside it (LpartyCodec.java), so a browser in the room follows
// exactly the rules the app does: outgoing state is diffed rather than intercepted, commands are
// ordered by (counter, id), heartbeats are followed from whoever acted last, drift is walked off by
// trimming the rate and jumped only when too wide. The reasoning behind each rule is in the Java.

export const T = {
  HELLO: 'hello', ME: 'me', STATE: 'state', SYNC: 'sync', ACT: 'act', URL: 'url', HOST: 'host',
  BYE: 'bye', HOLD: 'hold', READY: 'ready', GO: 'go', SESSION: 'jsess', BUFFERING: 'buf',
};
export const V = { RESUMED: 'resumed', PAUSED: 'paused', SEEKED: 'seeked' };
export const ACT = { PAUSED: 'paused', RESUMED: 'resumed', SEEKED: 'seeked', LEFT: 'left' };

export const TICK_MS = 250;
export const SETTLE_MS = 3000;
const BUFFER_WAIT_MAX_MS = 15000;
const HEARTBEAT_MS = 3000;
const LOCAL_ACTION_MS = 700;
const DRIFT_DEADBAND_MS = 300;
const DRIFT_HARD_SEEK_MS = 1500;
const CORRECTION_GAIN = 0.1;
const CORRECTION_MAX = 0.1;
const TARGET_STALE_MS = 15000;
const SPEED_EPSILON = 0.001;
const HARD_SEEK_COOLDOWN_MS = 3000;
const LOCAL_COMMAND_MS = 2000;
const JUMP_NOTICE_MS = 5000;
const SEEK_LEAD_MAX_MS = 3000;
const REPORT_GAP_MS = 1500;
const END_SLACK_MS = 1000;
const MEDIA_CONFIRM_MS = 10000;

// ---- The wire format --------------------------------------------------------------------------

export const wire = {
  positionMs: (f) => Math.max(0, Math.round((Number(f.p) || 0) * 1000)),
  playing: (f) => f.s === 'playing',
  hasSpeed: (f) => 'sp' in f,
  speed: (f) => (Number(f.sp) > 0 ? Number(f.sp) : 1),
  seq: (f) => (typeof f.sq === 'number' ? f.sq : -1),
  act: (f) => (f.v === V.PAUSED ? ACT.PAUSED : f.v === V.RESUMED ? ACT.RESUMED : f.v === V.SEEKED ? ACT.SEEKED : null),
  transport(type, pid, seq, posMs, playing, speed, verb, nick) {
    const f = { t: type, u: pid, s: playing ? 'playing' : 'paused', p: posMs / 1000, sq: seq, sp: speed };
    if (verb) {
      f.v = verb;
      f.n = nick;
    }
    return f;
  },
  named: (type, pid, nick) => ({ t: type, u: pid, n: nick || '' }),
  at: (type, pid, posMs) => ({ t: type, u: pid, p: posMs / 1000 }),
  go: (pid, posMs, playing) => ({ t: T.GO, u: pid, p: posMs / 1000, s: playing ? 'playing' : 'paused' }),
  goPlaying: (f) => !('s' in f) || f.s === 'playing',
  state(pid, roomName, owner, card, playing, posMs) {
    if (!card || !card.url) return null;
    return { t: T.STATE, u: pid, rn: roomName || '', own: owner, url: card.url, ti: card.title || '',
      po: card.poster || '', tm: card.tmdb || 0, src: card.source || '', ty: card.type || 'movie',
      s: playing ? 'playing' : 'paused', p: posMs / 1000 };
  },
  buffering: (pid, nick, value) => ({ t: T.BUFFERING, u: pid, n: nick || '', v: !!value }),
};

// ---- The engine -------------------------------------------------------------------------------

export class SyncEngine {
  constructor() {
    this.pid = '';
    this.nick = '';
    this.ownerPid = '';
    this.seq = 0;
    this.appliedSeq = -1;
    this.appliedPid = '';
    this.primed = false;
    this.lastPosMs = 0;
    this.lastPlay = false;
    this.lastSpeed = 1;
    this.lastAt = 0;
    this.targetKnown = false;
    this.lastFrameAt = 0;
    this.targetPosMs = 0;
    this.targetPlay = false;
    this.targetSpeed = 1;
    this.targetAt = 0;
    this.userSpeed = 1;
    this.lastSentAt = 0;
    this.settleUntil = 0;
    this.intentPlay = false;
    this.stalls = new Map();
    this.localBuffering = false;
    this.buffering = false;
    this.ended = false;
    this.arriving = false;
    this.durationMs = 0;
    this.reportPid = '';
    this.reportPosMs = 0;
    this.reportAt = 0;
    this.stallSince = 0;
    this.unconfirmedUntil = 0;
    this.lastHardSeekAt = 0;
    this.seekLeadMs = 0;
    this.jumpedAt = 0;
    this.jumpTargetMs = 0;
    this.localCommandAt = -LOCAL_COMMAND_MS;
    this.landedOnMs = -Infinity;
  }

  bind(pid, nick) {
    this.pid = pid;
    this.nick = nick;
  }

  setOwner(ownerPid) {
    this.ownerPid = ownerPid || '';
  }

  setBuffering(value) { this.buffering = value; }
  setEnded(value) { this.ended = value; }
  setDuration(value) { this.durationMs = value > 0 ? value : 0; }

  mediaChanged(confirmed, now) {
    this.targetKnown = false;
    this.landedOnMs = -Infinity;
    this.arriving = true;
    this.stallSince = 0;
    this.reportPid = '';
    this.unconfirmedUntil = confirmed ? 0 : now + MEDIA_CONFIRM_MS;
    this.lastHardSeekAt = 0;
  }

  mediaConfirmed() { this.unconfirmedUntil = 0; }
  trimmed() { return Math.abs(this.lastSpeed - this.userSpeed) > SPEED_EPSILON; }
  position() { return this.lastPosMs; }

  roomPositionMs(now) {
    return this.targetKnown ? Math.max(0, this.target(now)) : -1;
  }

  settle(until) {
    if (until > this.settleUntil) this.settleUntil = until;
  }

  seed(posMs, playing, now) {
    this.lastFrameAt = now;
    this.setTarget(posMs, playing, this.userSpeed, now);
  }

  reprime() { this.primed = false; }

  /** Sample the player and decide: {out: frames, seekToMs, play, speed, waitingFor}. */
  tick(now, posMs, play, speed) {
    const action = { out: [], seekToMs: -1, play: null, speed: null, waitingFor: null };
    if (!this.primed) {
      this.primed = true;
      if (Math.abs(speed - this.lastSpeed) > SPEED_EPSILON) this.userSpeed = speed;
      this.intentPlay = play;
      this.setLast(posMs, play, speed, now);
      return action;
    }
    const expected = this.lastPosMs + (this.lastPlay ? Math.round((now - this.lastAt) * this.lastSpeed) : 0);
    const speedChanged = Math.abs(speed - this.lastSpeed) > SPEED_EPSILON;
    const userAction = !this.ended && (speedChanged || play !== this.lastPlay
      || Math.abs(posMs - expected) > LOCAL_ACTION_MS);
    if (speedChanged) this.userSpeed = speed;
    const settling = now < this.settleUntil;
    const waiting = this.waitingFor(now);

    if (userAction && !settling) {
      this.seq++;
      this.appliedSeq = this.seq;
      this.appliedPid = this.pid;
      const verb = play !== this.lastPlay
        ? (play ? V.RESUMED : V.PAUSED)
        : (Math.abs(posMs - expected) > LOCAL_ACTION_MS ? V.SEEKED : null);
      this.intentPlay = play;
      this.localCommandAt = now;
      this.setTarget(posMs, play, this.userSpeed, now);
      action.out.push(wire.transport(T.ACT, this.pid, this.seq, posMs, this.intentPlay, this.userSpeed, verb, this.nick));
      this.lastSentAt = now;
    } else {
      if (this.targetKnown) this.intentPlay = this.targetPlay;
      if (!settling && !this.ended && waiting == null && now - this.lastSentAt >= HEARTBEAT_MS) {
        action.out.push(wire.transport(T.SYNC, this.pid, this.seq, posMs, this.intentPlay, this.userSpeed, null, this.nick));
        this.lastSentAt = now;
      }
    }

    if (this.jumpedAt !== 0 && posMs > this.jumpTargetMs) {
      this.seekLeadMs = Math.min(SEEK_LEAD_MAX_MS, now - this.jumpedAt);
      this.jumpedAt = 0;
    }
    if (this.targetKnown && now - this.lastFrameAt > TARGET_STALE_MS) this.targetKnown = false;
    if (!this.buffering) this.arriving = false;

    action.waitingFor = waiting;
    const wantPlay = this.intentPlay && waiting == null;
    let wantSpeed = this.userSpeed;
    if (this.targetKnown && wantPlay) {
      const drift = posMs - this.target(now);
      if (Math.abs(drift) > DRIFT_HARD_SEEK_MS && (!this.ended || drift > 0)
          && (this.arriving || (!this.buffering && !this.localBuffering)) && this.jumpAllowed(now)) {
        this.lastHardSeekAt = now;
        this.arriving = false;
        action.seekToMs = Math.max(0, this.target(now) + this.seekLeadMs);
        this.jumpedAt = now;
        this.jumpTargetMs = action.seekToMs;
      } else if (Math.abs(drift) > DRIFT_DEADBAND_MS) {
        let trim = (drift / 1000) * CORRECTION_GAIN;
        trim = Math.max(-CORRECTION_MAX, Math.min(CORRECTION_MAX, trim));
        wantSpeed = this.userSpeed - trim;
      }
    } else if (this.targetKnown && !this.targetPlay && !this.buffering && !this.localBuffering
        && this.jumpAllowed(now) && this.landedOnMs !== this.targetPosMs
        && Math.abs(posMs - this.targetPosMs) > DRIFT_HARD_SEEK_MS) {
      action.seekToMs = Math.max(0, this.targetPosMs);
      this.landedOnMs = this.targetPosMs;
      this.lastHardSeekAt = now;
      this.settle(now + SETTLE_MS);
    }
    if (wantPlay !== play) action.play = wantPlay;
    if (Math.abs(wantSpeed - speed) > SPEED_EPSILON) action.speed = wantSpeed;
    if (settling && this.targetKnown && Math.abs(posMs - this.target(now)) <= DRIFT_DEADBAND_MS) this.settleUntil = 0;
    this.setLast(action.seekToMs >= 0 ? action.seekToMs : posMs, wantPlay, wantSpeed, now);
    return action;
  }

  /** Take in a frame from another member; returns what to tell the viewer (an ACT value) or null. */
  onFrame(frame, now) {
    const type = frame.t;
    const framePid = frame.u || '';
    if (type === T.BUFFERING) {
      if (frame.v) this.stalls.set(framePid, { nick: frame.n || '', at: now });
      else this.stalls.delete(framePid);
      return null;
    }
    const isAction = type === T.ACT;
    if (!isAction && type !== T.SYNC) return null;
    const frameSeq = wire.seq(frame);
    if (frameSeq >= 0) this.seq = Math.max(this.seq, frameSeq);
    if (now - this.localCommandAt < LOCAL_COMMAND_MS) return null;
    if (isAction) {
      if (frameSeq >= 0) {
        if (frameSeq < this.appliedSeq || (frameSeq === this.appliedSeq && framePid <= this.appliedPid)) return null;
        this.appliedSeq = frameSeq;
      }
      this.appliedPid = framePid;
    } else if (this.pid === this.ownerPid) {
      return null;
    } else if (!this.appliedPid) {
      this.appliedPid = framePid;
    } else if (this.appliedPid !== framePid) {
      return null;
    }
    const framePos = wire.positionMs(frame);
    if (framePid !== this.reportPid) {
      this.stallSince = 0;
    } else if (!isAction && wire.playing(frame) && now - this.reportAt >= REPORT_GAP_MS) {
      const rate = wire.hasSpeed(frame) ? wire.speed(frame) : this.userSpeed;
      const moved = framePos - this.reportPosMs;
      const due = Math.round((now - this.reportAt) * Math.max(0.05, rate));
      if (moved >= 0 && moved * 2 < due) {
        if (this.stallSince === 0) this.stallSince = now;
        this.stalls.set(framePid, { nick: frame.n || '', at: this.stallSince });
      } else {
        this.stallSince = 0;
        this.stalls.delete(framePid);
      }
    }
    this.reportPid = framePid;
    this.reportPosMs = framePos;
    this.reportAt = now;
    if (this.durationMs > 0 && framePos >= this.durationMs - END_SLACK_MS) return null;
    if (this.unconfirmedUntil !== 0) {
      if (now < this.unconfirmedUntil) return null;
      this.unconfirmedUntil = 0;
    }
    const jumped = this.targetKnown && Math.abs(framePos - this.target(now)) > JUMP_NOTICE_MS;
    this.lastFrameAt = now;
    this.setTarget(framePos, wire.playing(frame), wire.hasSpeed(frame) ? wire.speed(frame) : this.userSpeed, now);
    this.userSpeed = this.targetSpeed;
    const act = isAction ? wire.act(frame) : null;
    return act || (jumped ? ACT.SEEKED : null);
  }

  forget(memberPid) {
    if (!memberPid) return;
    this.stalls.delete(memberPid);
    if (memberPid === this.appliedPid) this.appliedPid = '';
  }

  localBufferingFrame(value) {
    if (this.localBuffering === value) return null;
    this.localBuffering = value;
    return wire.buffering(this.pid, this.nick, value);
  }

  playing() { return this.intentPlay; }

  waitingFor(now) {
    if (this.localBuffering) return null;
    for (const [pid, stall] of this.stalls) {
      if (now - stall.at > BUFFER_WAIT_MAX_MS) {
        this.stalls.delete(pid);
        continue;
      }
      return stall.nick;
    }
    return null;
  }

  setLast(posMs, play, speed, now) {
    this.lastPosMs = posMs;
    this.lastPlay = play;
    this.lastSpeed = speed;
    this.lastAt = now;
  }

  setTarget(posMs, play, speed, now) {
    this.targetPosMs = posMs;
    this.targetPlay = play;
    this.targetSpeed = speed <= 0 ? 1 : speed;
    this.targetAt = now;
    this.targetKnown = true;
  }

  jumpAllowed(now) { return now - this.lastHardSeekAt > HARD_SEEK_COOLDOWN_MS; }

  target(now) {
    return this.targetPosMs + (this.targetPlay ? Math.round((now - this.targetAt) * this.targetSpeed) : 0);
  }
}
