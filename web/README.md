# Prism Player on the web

`together/` is the watch-together page that Prism Player's invite links open. In a browser it joins the
room and plays the video there, in step with everyone else; on Android it offers to open Prism Player.

- `mkv.js` repackages MKV as MP4 in the browser (no re-encoding) for browsers that can't open MKV
  themselves, such as Safari. It needs the video's server to let web pages read it (CORS with ranges).
- `sync.js` and `room.js` are ports of Prism Player's `SyncEngine`, `TogetherManager` and `Relay`
  (`app/src/main/java/com/brouken/player/together/`), so a browser follows the room by the same rules.
- `player.js` picks how to play: the browser's own player, hls.js for HLS, or the repackager.

Published by `.github/workflows/pages.yml`. No build step: plain JavaScript modules.
