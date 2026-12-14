// Prism Player watch together, web edition: the page. Joins the room named in the link, plays what
// the room plays on a <video> element, and keeps it in step through room.js. When the video cannot
// play in this browser, says why and what would work instead, rather than leaving a black screen.

import { Room, inviteFrom, isCode, extra, sessionTitle, setRelay } from './room.js';
import { openMedia, CannotPlay } from './player.js';
import { ACT } from './sync.js';

const APP_PACKAGE = 'io.github.imperatore31.dvplayer';
const $ = (id) => document.getElementById(id);
const video = $('video');

const params = new URLSearchParams(location.search);
let invite = inviteFrom(params.get('room') || params.get('code') || '');
// The same relay setting Prism Player has; only for rooms whose members all changed it.
if (params.get('relay')) setRelay(params.get('relay'));
let room = null;
let media = null;
let opening = false;
let started = false;
const isAndroid = /Android/i.test(navigator.userAgent);
const isApple = /iP(hone|ad|od)|Macintosh/.test(navigator.userAgent) && !/Chrome|CriOS|Edg/.test(navigator.userAgent);

// ---- Names ---------------------------------------------------------------------------------------

const FIRST = ['Sunny', 'Quiet', 'Lucky', 'Brave', 'Gentle', 'Clever', 'Happy', 'Cosy', 'Swift', 'Calm',
  'Bright', 'Merry', 'Bold', 'Witty', 'Mellow', 'Jolly', 'Kind', 'Breezy', 'Snappy', 'Starry'];
const SECOND = ['Otter', 'Falcon', 'Panda', 'Comet', 'Maple', 'Pebble', 'Lynx', 'Koala', 'Harbor', 'Willow',
  'Badger', 'Meteor', 'Heron', 'Cedar', 'Puffin', 'Robin', 'Tiger', 'Nimbus', 'Fox', 'Orca'];
function randomName() {
  const pick = (list) => list[crypto.getRandomValues(new Uint32Array(1))[0] % list.length];
  return `${pick(FIRST)} ${pick(SECOND)}`;
}

function storedName() {
  try {
    return localStorage.getItem('prism-together-name') || '';
  } catch {
    return '';
  }
}

function storeName(name) {
  try {
    localStorage.setItem('prism-together-name', name);
  } catch {}
}

// ---- Join screen ---------------------------------------------------------------------------------

function showJoin() {
  $('join').hidden = false;
  $('watch').hidden = true;
  $('nick').value = storedName() || randomName();
  if (invite) {
    $('join-room').innerHTML = `Room <b>${escape(invite.code)}</b>`;
    $('code-fields').hidden = true;
  } else {
    $('join-room').textContent = 'Enter the room code you were sent';
    $('code-fields').hidden = false;
    const code = params.get('room') || '';
    if (isCode(code)) $('code').value = code.toUpperCase();
  }
  if (isAndroid && invite) {
    // Prism Player opens the very same link; if it is not installed, this page again.
    const link = $('open-app');
    const target = `${location.host}${location.pathname}${location.search}`;
    link.href = `intent://${target}#Intent;scheme=https;package=${APP_PACKAGE};`
      + `S.browser_fallback_url=${encodeURIComponent(location.href)};end`;
    link.hidden = false;
  }
}

function escape(text) {
  return String(text).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
}

$('join-form').addEventListener('submit', (event) => {
  event.preventDefault();
  if (!invite) {
    const code = $('code').value.trim().toUpperCase();
    if (!isCode(code)) {
      showJoinError('A room code has 6 letters or digits.');
      return;
    }
    invite = { code, password: $('password').value };
  }
  const nick = $('nick').value.trim() || randomName();
  storeName(nick);
  // Started from a tap, so this element may play with sound later on, when the video is ready.
  video.muted = false;
  const p = video.play();
  if (p && p.catch) p.catch(() => {});
  start(nick);
});

function showJoinError(text) {
  $('join-error').textContent = text;
  $('join-error').hidden = false;
}

// ---- In the room ---------------------------------------------------------------------------------

async function start(nick) {
  $('join').hidden = true;
  $('watch').hidden = false;
  setBusy(`Joining room ${invite.code}…`);
  room = new Room(host);
  await room.join(invite.code, invite.password, nick);
}

$('leave').addEventListener('click', () => {
  if (room) room.leave();
  room = null;
  if (media) media.destroy();
  media = null;
  started = false;
  $('problem').hidden = true;
  document.querySelector('.stage').hidden = false;
  $('note').hidden = true;
  showJoin();
});

function setBusy(text) {
  $('busy').hidden = !text;
  $('busy-text').textContent = text || '';
}

function showProblem(title, text, detail = '') {
  setBusy('');
  $('problem-title').textContent = title;
  $('problem-text').textContent = text;
  $('problem-detail').textContent = detail;
  $('problem').hidden = false;
  // Nothing to show: an empty player above the explanation only confuses it.
  document.querySelector('.stage').hidden = true;
}

function showNote(text) {
  $('note').textContent = text;
  $('note').hidden = !text;
}

function toast(text) {
  if (!text) return;
  const el = document.createElement('div');
  el.className = 'toast glass';
  el.textContent = text;
  $('toasts').appendChild(el);
  setTimeout(() => el.remove(), 3500);
}

/** What the page tells the room about the player, and how the room moves it. */
const host = {
  ready: () => !!media && video.readyState >= 1,
  positionMs: () => Math.max(0, Math.round((video.currentTime - (media ? media.offset() : 0)) * 1000)),
  playWhenReady: () => !video.paused,
  speed: () => video.playbackRate || 1,
  buffering: () => !video.paused && video.readyState < 3,
  ended: () => video.ended,
  durationMs: () => (Number.isFinite(video.duration) ? Math.max(0, (video.duration - (media ? media.offset() : 0)) * 1000) : 0),
  bufferedAheadMs() {
    const t = video.currentTime;
    for (let i = 0; i < video.buffered.length; i++) {
      if (video.buffered.start(i) <= t + 0.25 && video.buffered.end(i) > t) return (video.buffered.end(i) - t) * 1000;
    }
    return 0;
  },
  bufferFull: () => video.readyState >= 4,
  playingUri: () => (room && room.session && media ? room.session.uri : null),
  applySeek(ms) {
    video.currentTime = ms / 1000 + (media ? media.offset() : 0);
  },
  applyPlay(play) {
    if (play) {
      const p = video.play();
      if (p && p.catch) {
        p.catch((e) => {
          // Not allowed without a tap (a browser that did not count the join button): ask for one.
          if (e && e.name === 'NotAllowedError') $('tap').hidden = false;
        });
      }
    } else {
      video.pause();
    }
  },
  applySpeed(speed) {
    try {
      video.playbackRate = speed;
    } catch {}
  },
  onChanged: updateStatus,
  onAction(nick, act) {
    const who = nick || 'Somebody';
    if (act === ACT.PAUSED) toast(`${who} paused`);
    else if (act === ACT.RESUMED) toast(`${who} played`);
    else if (act === ACT.SEEKED) toast(`${who} jumped`);
    else if (act === ACT.LEFT) toast(`${who} left`);
  },
  onJoinFailed(reason) {
    room = null;
    if (reason === 'no-room') {
      showProblem('No room with that code', 'Check the code with whoever sent it. If the room has a password, it has to be in the link, or typed in with the code.');
    } else {
      showProblem("The room didn't answer", "Somebody is in it, but nobody sent what's playing. The host may not have started a video yet: try again in a moment.");
    }
  },
  openSession,
};

$('tap').addEventListener('click', () => {
  $('tap').hidden = true;
  video.play().catch(() => {});
});

function updateStatus() {
  if (!room) return;
  const parts = [`Room ${room.code}`];
  parts.push(`${room.peers} watching`);
  if (!room.connected) parts.push(room.everConnected ? 'reconnecting…' : 'connecting…');
  if (room.hold) parts.push('letting everyone catch up…');
  else if (room.waitingForNick) parts.push(`waiting for ${room.waitingForNick}`);
  $('status').textContent = parts.join('  ·  ');
  const title = room.session ? sessionTitle(room.session) : '';
  $('title').textContent = title || 'Watch together';
  document.title = title ? `${title} · Watch together` : 'Watch together · Prism Player';
}

/** The room says what to play: open it, and say plainly if it cannot be played here. */
async function openSession(session) {
  if (opening) return;
  opening = true;
  $('problem').hidden = true;
  document.querySelector('.stage').hidden = false;
  showNote('');
  if (media) {
    media.destroy();
    media = null;
  }
  setBusy('Opening the video…');
  const headers = extra(session, 'headers');
  try {
    media = await openMedia(video, session.uri, { onNote: onPlayerNote, repackage: params.has('repackage') });
    setBusy('');
    started = true;
    // Start where the room is rather than at the beginning.
    const roomAt = room ? room.roomPositionMs() : -1;
    const startAt = roomAt >= 0 ? roomAt : Number(extra(session, 'position')) || 0;
    if (startAt > 1000) host.applySeek(startAt);
    updateStatus();
  } catch (e) {
    const reason = e instanceof CannotPlay ? e.reason : 'format';
    explain(reason, e.detail || '', Array.isArray(headers) && headers.length > 0);
  } finally {
    opening = false;
  }
}

function onPlayerNote(kind, detail) {
  if (kind === 'no-sound') {
    const what = detail ? ` (${detail})` : '';
    const where = isApple ? 'Chrome or Edge' : 'Safari, or Edge on Windows,';
    showNote(`No sound: this browser can't play this video's audio${what}. ${where} may; so does Prism Player on Android.`);
  } else if (kind === 'stopped') {
    showNote(`The video stopped loading: ${detail}`);
  }
}

const ELSEWHERE = 'Prism Player on Android plays it.';

function explain(reason, detail, hadHeaders) {
  const where = isApple ? 'Chrome or Edge on a computer can usually open it; ' : '';
  switch (reason) {
    case 'insecure':
      showProblem("This browser won't load this video", `Its link starts with http://, and a secure page isn't allowed to play an insecure video. ${ELSEWHERE}`);
      break;
    case 'mkv-blocked':
      showProblem("This MKV can't be opened here",
        `This browser can't play MKV files by itself, and the video's server doesn't let web pages read it to repackage it. ${where}${ELSEWHERE} Or ask the host to pick an MP4 source.`);
      break;
    case 'mkv-no-mse':
      showProblem("This browser can't play MKV", `Try a newer version of Safari, Chrome or Edge. ${ELSEWHERE}`);
      break;
    case 'video-codec':
      if (/hvc1|hev1|HEVC/i.test(detail)) {
        showProblem("This browser can't decode this video",
          `It's HEVC (H.265). Safari on iPhone, iPad and Mac plays it, and so does Edge on most Windows PCs. ${ELSEWHERE}`, detail);
      } else {
        showProblem("This browser can't decode this video", `Its format isn't one this browser plays. ${ELSEWHERE}`, detail);
      }
      break;
    case 'dolby-vision':
      showProblem('Dolby Vision only', `This video is Dolby Vision profile 5, which only plays on devices with Dolby Vision (recent iPhones, iPads and Macs in Safari). ${ELSEWHERE}`, detail);
      break;
    case 'mkv-broken':
      showProblem("Couldn't read this video", `The file didn't read as a complete MKV. ${ELSEWHERE}`, detail);
      break;
    case 'bad-link':
      showProblem("This video can't be played in a browser", `What the room is playing isn't a web link. ${ELSEWHERE}`);
      break;
    case 'blocked':
    case 'format':
    default:
      showProblem("This video can't play in this browser",
        hadHeaders
          ? `The host's app sends this video with its own login details, which a browser can't send. ${ELSEWHERE}`
          : `Either its format isn't one browsers play, or its server only lets apps open it. ${where}${ELSEWHERE}`,
        detail);
      break;
  }
  setBusy('');
}

video.addEventListener('playing', () => {
  $('tap').hidden = true;
});
video.addEventListener('waiting', () => {
  if (started && !video.paused) setBusy('');
});

showJoin();
