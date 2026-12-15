<p align="center"><img src="web_hi_res_512.png" width="128" alt="Prism Player icon"></p>

# Prism Player

**A video player for Android phones, tablets and Android TV in Apple's Liquid Glass style, with real-time Dolby Vision profile 7 → 8.1, Dolby Atmos, and the details, ratings and skip buttons of a streaming app**

> **📱📺 One download for phones, tablets and TVs:** the same APK installs on Android phones and tablets and on Android TV, Google TV and Fire TV. Prism Player sees which it's running on each time it starts: the touch layout on a phone or tablet, the remote-friendly TV layout on a TV (see [Android TV](#android-tv)).

**Prism Player** (formerly Prism Player, Nuvio Companion Player) started as an external player for [Nuvio](https://github.com/NuvioMedia/NuvioMobile) and works with any app that opens videos in another player, or on its own. It is a fork of [DV Player](https://github.com/imperatore31/JustPlayerDV) by imperatore31, which is an unofficial fork of [Just (Video) Player](https://github.com/moneytoo/Player) by Marcel Dopita. It keeps everything they do and adds a new look, streaming-app screens, and audio and subtitle tools; see the [release notes](RELEASE_NOTES.md) for everything that changed.

**[⬇️ Download the latest version](../../releases/latest)** (one APK for phones, tablets and Android TV) · on a TV, in the Downloader app: `https://github.com/avikshith2609/NCP-Nuvio-Companion-Player-/releases/latest/download/PrismPlayer.apk` · **[Original DV Player](https://github.com/imperatore31/JustPlayerDV)**

---

## Dolby Vision

### The problem
UHD Blu-ray remuxes (e.g. MKV files made with MakeMKV) use **Dolby Vision profile 7** (MEL or FEL). Almost all Android phones and tablets with Dolby Vision only support **profile 8.1**: they either fail to play these files or show plain HDR10.

### The solution
Prism Player converts the video **while playing it**, with no temporary files and no re-encoding:
- the enhancement layer (EL) is dropped,
- every Dolby Vision RPU is rewritten as a profile 8.1 RPU (like `dovi_tool -m 2 convert --discard`: MEL is converted losslessly, FEL loses its enhancement layer),
- the video is handed to the device decoder as Dolby Vision 8.1.

It also works when streaming, e.g. from **Emby / Jellyfin / Plex** with *Direct Play* (original MKV file, no transcoding) or from **Stremio**, and in general from any app that can open videos in an external player. CPU usage is negligible.

Prism Player also always uses the **Dolby Vision decoder** for Dolby Vision videos, even when the device declares lower capabilities than it actually has (e.g. "P8 FHD 30" on a tablet that plays 4K just fine). In that case Just Player 0.219 plays 4K Dolby Vision as plain HDR10.

### Experimental: Dolby Vision → HDR10+
On devices **without Dolby Vision but with HDR10+** (e.g. Samsung and Google Pixel), Prism Player can play Dolby Vision videos (profile 7 MEL/FEL and profile 8.1) as HDR10 with **HDR10+ dynamic metadata** derived scene by scene from the Dolby Vision metadata. It is an approximation: better than static HDR10, but not identical to Dolby Vision. If the file already carries HDR10+ metadata, the original metadata is used.

## Audio: Dolby Digital Plus (E-AC-3), Dolby Atmos and more

### Formats and decoders
- **Dolby Digital Plus (E-AC-3)**, including **Dolby Atmos carried in E-AC-3**, and **Dolby Digital (AC-3)** are decoded by the device's own Dolby decoder (setting *Decoder priority*: *Prefer device decoders*, the default).
- Formats the device has no decoder for (usually **TrueHD**, often **DTS**) are decoded by the app's FFmpeg decoders.
- **Decoder fallback:** if the device's audio decoder fails on a file (e.g. with some Dolby Digital Plus tracks), the video restarts by itself from the same point with the app's FFmpeg decoder, instead of stopping with an error.

### Centred dialogue on the built-in speakers (this fork)
The player engine (AndroidX Media3) hands multichannel audio to the system with every channel, and the device then mixes it down for its speakers. On some devices this pulled the dialogue to the left speakers (seen on a Samsung Galaxy Tab S11 Ultra with One UI 9, with E-AC-3 and TrueHD). Other apps usually hand the speakers a stereo mix, with the centre channel in the middle.

Prism Player now does the same, only on the built-in speakers, which play stereo anyway:
- **Dolby Digital Plus (E-AC-3) and Dolby Digital (AC-3):** the device's Dolby decoder makes the stereo mix itself, as it does for other apps.
- **TrueHD, DTS and other multichannel audio decoded by the app:** Prism Player mixes it to stereo itself, with the centre channel equally on both sides (standard stereo mix, without the LFE channel) and a limiter against clipping.
- The device's own sound effects (e.g. Dolby Atmos on Samsung devices) still apply, as for other apps.
- **Headphones, HDMI (TV or AV receiver), Bluetooth and USB:** unchanged, they still get every channel (5.1, 7.1).
- The output is checked when a track starts playing: after switching between the speakers and another output, the new setting applies from the next track or video.

### 7.1 virtual surround for headphones
With any headphones or earphones (wired, USB-C or Bluetooth) Prism Player can make the audio sound as if it came from **real speakers around you**: the dialogue from the screen in front, the surrounds at the sides and behind. It works with stereo and with 5.1/7.1 decoded by the player (AC-3, E-AC-3, DTS, TrueHD…) and uses a measured profile built into the app.
- Enable **Virtual surround for headphones** in the *Headphone virtual surround* section of the settings. There is nothing else to tune.
- A surround icon appears in the player: **tap** it to compare with the original sound.
- Turn off the spatial audio of the phone and of the headphones (and the built-in one, if your earphones have it), otherwise the effect is applied twice.
- Without headphones the audio is the normal one; with HDMI output to a TV or receiver the effect stays off.

## Controls
Prism Player's controls are made for holding a big tablet in your hands:
- **Look:** like the players of streaming apps: a back button and the centred title ("Community" over "Season 3 · Episode 16") at the top, plain white play and back/forward 10 s icons in the middle, and the time bar and buttons floating over a dark gradient at the bottom, without a panel.
- **Time bubble:** dragging the time bar shows the time above the scrubber.
- **Loading screen:** while the stream loads (at the start, or when it stalls for more than a moment), the show's or film's own logo breathes in the middle, over its artwork at the start and over the paused picture later, as in Nuvio. Without a logo, the title in large type. The logo and artwork come from Stremio's Cinemeta catalogue (Nuvio doesn't send them); turn it off with **Title logo while loading**.
- **Age rating and content warnings:** when a video starts, its US age rating (*TV-MA*, *PG-13*) and IMDb's parents guide (e.g. *Violence · Moderate*) show at the top left for 10 seconds, as in Nuvio. While the controls are showing they sit below the media info panel instead of covering it. Turn it off with **Content warnings**.
- **Pause screen:** after 7 seconds paused, the controls give way to a "You're watching" screen laid out like a details page, over the show's or film's artwork on the left half, softening and fading into the paused picture: its own logo (its name when there's none), the number of seasons (or the year and running time) with the age rating (*TV-MA*, *PG-13*), the ratings, genres, director or creators, the main cast, the episode and its summary (or the film's), the time left and the source. Tap to bring the controls back.
- **Resume or start over:** a video Prism Player remembers asks *Resume from 12:34* or *Start over* with two glass buttons (or always resumes, or always starts over: *A video you started before* in the settings). Videos from apps that send their own position (Nuvio) resume as before.
- **AI upscaling (the sun button in the dock):** videos under 4K that aren't Dolby Vision are upscaled 2x on the GPU by a neural network when the screen is clearly bigger than the picture: **FSRCNNX** (igv) for films and series, **Anime4K** (bloc97) for anime. Both are mpv user shaders, shipped unchanged in `app/src/main/assets/upscale` and run by Prism Player's own mpv shader runner on Media3's video effects (`picture/upscale/`). FSRCNNX works on the brightness, as in mpv; Anime4K on the colour picture. HDR10 and HLG are coded to PQ for the networks and back, so they stay HDR. Anime is told by the title's genres and country (Cinemeta), Japanese audio, or an anime-style release name; the panel can pick the model for one video. *Standard* (FSRCNNX 8, Anime4K M: Restore + Upscale) or *High* (FSRCNNX 16, Anime4K Restore M + Upscale VL). The GPU time of each frame is measured (where the GPU reports it); if the device falls behind, High eases to Standard and then upscaling turns off for that video.
- **Picture adjustments and ambient light (the sun button in the dock):** *Adjustments* has the presets *Vivid*, *Cinema*, *Bright* and *Night*, or brightness, contrast, saturation, gamma, warmth, shadows and sharpness, done on the GPU in one pass (Media3 video effects) for SDR video; HDR and Dolby Vision are left as they are. *Ambient light* fills the black bars from the picture (a style remembered for each orientation and picture shape: wide films, widescreen, 4:3 and narrower): *Glow*, *Cinema*, *Echo* or *Mirror*, with brightness and reach, changing with the picture frame by frame (each video frame is copied as it's shown). It's drawn as the *Ambient light for YouTube* extension (WesselKroos/youtube-ambilight, MIT) does it: a small, softened copy of the frame projected out past the picture, at full strength next to it and easing out towards the screen's edge. It starts at the picture's real edge: black bars that are part of the video itself (a 2.39:1 film in a 16:9 file) are found and lit too. Subtitles get a soft dark halo while it's on.
- **Volume to 200%:** *Volume* in the Audio panel goes past the device's maximum.
- **Picture panel (zoom button):** as in VLC or Kodi. *Zoom* (50% to 300%, in 5% steps) shows the picture a little larger, for smaller black bars without stretching it; then *Fit* (the whole picture), *Fill screen* (no black bars, the edges are cut), *Stretch*, or a shape: 4:3, 16:10, 16:9, 1.85:1, 2:1, 21:10, 21:9, 2.35:1 or 2.39:1. The panel stays open so you can try them one after another; the choice is kept for the video. Pinch to zoom still works.
- **Details in your language:** with a free TMDB API key (*TMDB API key* in the settings), the summary, episode title, genres and title logo are shown in the device's language when TMDB has them. The details screen, content warnings, Skip buttons and picture panel are translated into Spanish, Portuguese, French, German and Italian.
- **Ratings:** the IMDb rating, and the Rotten Tomatoes critics and audience scores (with Prism Player's own tomato and popcorn icons) when an MDBList API key is set in the settings (free at mdblist.com; the same key Nuvio uses for its ratings). For an episode, the show's ratings. Details come from Stremio's Cinemeta catalogue.
- **Bottom controls:** the time bar, the time and all the buttons, lifted off the bottom edge. On tablets they stay clear of the side edges where your thumbs and palms rest (the grip band plus a margin, up to 1280 dp wide). On phones they fill the width.
- **Grip guard (tablets):** touches that start at the very left or right edge (about 7% of the width) are ignored when they're a resting thumb (held down) or a palm (a large touch): they don't show or hide the controls, seek or change the brightness or volume. A quick tap with a fingertip there still works. Another finger works as usual at the same time, and the buttons are never affected.
- **Centre:** round back 10 s, play/pause and forward 10 s buttons. Tapping back/forward spins its arrow and shows the amount (adding up: *+20 s*) just above it.
- **Time (tablets):** the time bar runs the full width of the dock; the time sits between the buttons below it, with the time the video ends: *12:34 / 45:00 · ends 5:42 PM* (the end time is left out when there isn't room).
- **Subtitles and the dock:** while the controls show, subtitles move up above the dock and come back down with it, following it frame by frame as it slides and fades (*Subtitles move up above the controls* in the settings turns it off).
- **Hold for 2×:** touch and hold anywhere on the video to play at double speed until you let go.
- **Lock:** *Lock the screen* in the gear's panel; touch and hold to unlock.
- **Gestures:** double tap on the left or right side to go back or forward 10 s (shown as a round disc with the amount, e.g. *+20 s*); swipe left or right to move through the video (shown as *+0:15* and *12:34 / 45:00*); pinch to zoom. Swiping up and down never changes the brightness or volume: the device's own are used.
- **Title:** the release name is cleaned up: *Dune.Part.One.2021.2160p.UHD.BluRay.REMUX.mkv* shows as **Dune Part One (2021)**, an episode as **Show Name · S01E02**.
- **Subtitles, Audio and Speed buttons:** each opens its own panel just above the dock, centred on the button (not at the screen edge). *Audio* lists the audio tracks with their language, codec and channels. *Subtitles* lists the subtitle tracks, an *Off* choice, *Open a subtitle file…* and the size, position and sync settings (below). The gear opens the playback speed; hold it for all the settings. Tap outside a panel to close it; the controls stay visible while a panel is open.

## Subtitles
**Look:** white, medium weight, with a soft drop shadow, as in streaming apps (the system caption settings still apply when set).

**Auto sync (from Nuvio):** when a subtitle sent by Nuvio is turned on, Prism Player compares its timing with the subtitles built into the video (read from the file's index, or seen as the video plays) and fixes it: the offset, a different frame rate, and even parts cut differently. If that subtitle doesn't match the video, the other subtitles are tried and the best match is used. The fixed copy is loaded in its place (the video reloads for a moment) and a message says so. The *Subtitles* panel shows the result (*Synced*, *Already in sync*, *Doesn't match this video*, *No built-in subtitles*…); tap it to sync again. It needs a video with built-in subtitles (most Blu-ray remuxes have them). Turn it off with **Auto sync subtitles** in the settings. Manual Delay and Made for still work on top.

**English subtitles found online:** when a video from Nuvio has no English subtitles in text (only picture-based ones such as a Blu-ray's PGS subtitles, which can't be restyled, or none at all), Prism Player fetches up to three English subtitles from [OpenSubtitles](https://www.opensubtitles.org) through Stremio's OpenSubtitles add-on (the source Nuvio uses too), preferring ones made for the same release and not SDH or cinema recordings. The best is turned on and timed to the video by Auto sync (the picture-based subtitles serve as its reference); the others are in the Subtitles panel as *English (OpenSubtitles) 2* and *3*. Turn it off with **Find English subtitles online**.

**English subtitles by themselves:** when a video starts, Prism Player turns on its best English subtitle, so you don't have to pick one: SRT first, then other text formats (ASS, WebVTT…), then image subtitles (PGS); regular subtitles before SDH; forced/"signs & songs" and commentary tracks only if there's nothing else. Tracks without a language code (e.g. those sent by Nuvio add-ons) are recognised by their name. A subtitle you pick (or *Off*) is kept for that video. Turn it off with **Turn on English subtitles** in the settings.

The *Subtitles* panel starts with the size, position and sync settings, then *Off*, *Open a subtitle file…* and the tracks, English ones first. Names like *[AIO Streams] Korean (AIO Streams)* show as **Korean**, with *AIO Streams* below.
- **Size:** 50% to 250% of the usual size, in 10% steps. Kept for the next videos.
- **Position:** **↑** moves the subtitles up, **↓** down, by 1% of the screen height (5% when held), from 5% below their usual place to 40% above it. Kept for the next videos.
- **Delay (sync):** shifts the subtitles against the audio, from −60 s to +60 s. Subtitles come too early: tap **+** to delay them; too late: tap **−**. A tap moves 0.05 s, holding a button moves 1 s, tapping the value resets it. The delay is for the current video and goes back to 0 for the next one.
- **Made for (frame-rate fix):** for subtitles from add-ons or files. Subtitles made for a release with another frame rate drift further off as the video goes on, e.g. subtitles made for a 23.976 fps web release on a 24 fps Blu-ray. Prism Player knows the video's frame rate (shown in the media info), so you pick the frame rate the subtitles were made for: *As video*, 23.976, 24 or 25 fps; the timing is stretched to match (24 fps video, 23.976 fps subtitles: 0.1%, about 1.3 s over a 22-minute episode). Then fine-tune with Delay. When the video's frame rate is unknown the row shows a speed in % instead. The video reloads for a moment after a change, so the subtitles are read again with the new timing; seeking stays exact. Goes back to *As video* for the next video.

Automatic subtitle sync (matching the subtitles to the speech, as in Nuvio) is not included: it needs speech detection on the audio, which Prism Player doesn't have.

## The start page and network folders
Opened from the launcher (phone, tablet or TV), Prism Player shows a start page: **Continue** (the last video), **Videos on this device** by folder, **Open a file**, **Open a link**, **Favorites** and the **network places**: SMB 2/3 shares, WebDAV, DLNA/UPnP media servers and TorrServer, found with **Find on this network** or added by address (with a user name and password when needed). A folder's videos play as a playlist, each resuming where it was left. Long-press a row (Menu on a remote) for Favorites, Sign in and Remove. The network code is Just+ Player's (`SmbFiles`, `DavFiles`, `DlnaFiles`, `TorrFiles` and their discovery). Apps that open a video still go straight to the player.

## Equalizer, language, updates
- **Equalizer** (Audio panel): 10 bands with Just+ Player's presets (Film, Voice, Bass, Treble, TV speakers) or your own, on decoded sound, with night mode and the dialogue boost.
- **App language** in the settings, on any Android version.
- **Updates**: *Check for updates* in the settings, and the start page checks by itself at most twice a day; the new release's notes, then Android's installer.
- **Errors** say what happened in plain words; *Details* can be copied or shared (on phones).

## Watch together
Play the same internet video in step with others, each on their own device: *Watch together* in the speed panel (⋯) creates a room (a six-character code, an optional password, an invite link; a QR code on a TV), joins one by code or from the public list, or opens an invite link. Play, pause, seek and speed are shared; audio and subtitles are not. Rooms use [LAMPA](https://github.com/lampa-app/LAMPA)'s `lparty` protocol over a WebSocket relay, so viewers in LAMPA's web player can join (Just+ Player's code, `together/`). Settings: your name in rooms, a default password, the relay address.

**Joining from any device, no app needed.** The invite link opens Prism Player's own page ([web/together](web/together), on GitHub Pages): in a browser on an iPhone, iPad, Mac or PC it joins the room and plays the video right there, in step with everyone (it follows the room with the same rules as the app: the sync engine is ported line for line). On Android it offers *Open in Prism Player*, and Prism Player opens the link too. Browsers play MP4 and HLS everywhere; MKV plays in Chrome, Edge and Firefox, and in Safari it's repackaged as MP4 on the fly (no re-encoding, nothing lost) when the video's server lets web pages read it. When something can't play, the page says why and what would (HEVC needs Safari or a PC that decodes it; Dolby audio has no sound in Chrome; DTS and TrueHD have none in any browser). The *Watch together* panel says which browsers can join before the room is made, so a source they can play can be picked in Nuvio first.

## Playlists, qualities and voices (for apps that open Prism Player)
Prism Player reads [Just+ Player's Playlist API](https://github.com/just-plus-player/just-plus-player/blob/master/docs/PLAYLIST_API.md) (a `playlist` Bundle of items) and MX Player's `video_list` extras, so an app can send a whole season: each item's stream (or its `qualities` and `voices`), title, episode, ids, subtitles, segments, headers, logo and backdrop, a start position or a clip of a file. The next item starts when one ends (*Play the next video* in the settings), *Episodes*, *Quality* and *Voice* are in the speed panel (⋯), and the result (`index`, `position_sec`, `positions_sec`, `end_by`, `history`…) goes back to the app and to its `result_callback`. One video can also come with `headers`, `logo`, `background` and `quality_levels` / `quality_urls`.

## Skip intros, recaps and credits
Prism Player finds the intro, recap, preview and credits times of an episode or film in three places, best first:

1. **The video's own chapters**, when they're named for what they are (*Intro*, *Opening*, *OP2*, *Credits*, *Ending*, *Recap*, *Preview*…). "Mid-credits scene" isn't skipped.
2. **The app that opened it:** Nuvio sends the times it found when **Send Intro and Outro Timestamps** is on in its external player settings (LAMPA's `segments` are read too).
3. **Online**, by the title's IMDb or TMDB id (sent by the app, or found from the video's name): IntroDB, TheIntroDB, SkipDB, AniSkip, Anime Skip, Kodik, Bilibili, iQIYI and Tencent are asked together and vote on the times (Just+ Player's lookup). The online times fill in the kinds the app didn't send (Nuvio's credits but not its intro, say).

They're **marked on the time bar** (intros and recaps in blue, credits in amber). For intros/recaps and for credits separately, choose a **Skip button for 5 seconds**, a **Skip button for the whole part**, **automatically** (announced 3 seconds before, with *Cancel*), or **only marked**. After a skip, **Undo** takes you back. Long-press the Skip button (or *Skipping* in the speed panel) for the modes, *Don't skip in this video* and *Move the marks* (for a cut that starts earlier or later). Skipping credits that run to the end of the video ends it, so you go back to Nuvio with the episode watched.

## Media info
Tap the screen: next to the controls, a small panel in the top left corner shows what's playing. It hides with the controls, so nothing is drawn over the video while it plays.
- **Source:** e.g. *UHD Blu-ray Remux · MKV*, *WEB-DL (Netflix) · MKV*. Read from the stream's real file name (the name the server gives it, or the address it redirects to, since Nuvio sends only a clean title), else the address; the container (*MKV*, *MP4*) comes from the file itself, so there is always a Source line.
- **Video:** resolution, frame rate, codec (HEVC, AV1, H.264…) and bitrate.
- **Range:** on the Source line when both fit there. *SDR*, or the HDR format: *Dolby Vision* with its profile, *Dolby Vision 8.1 · converted from profile 7 MEL/FEL*, *HDR10+* (the file's own metadata), *HDR10+ · converted from Dolby Vision*, *HDR10*, *HLG* or *SDR*.
- **Audio:** codec (Dolby Digital Plus, Dolby TrueHD, DTS…, with *Atmos* when the track carries Dolby Atmos), channels (5.1, 7.1…), sample rate and bitrate. Atmos is read from the first frames of the track (Dolby Digital Plus with joint object coding, TrueHD with a 16-channel presentation), since MKV files don't state it; the *Audio* panel shows it too.

Most files (e.g. MKV remuxes) don't state the bitrate of each track, so Prism Player measures it from the file as it plays: the values shown are the average of the last few seconds around the playback position. Turn the panel off with **Show media info with the controls** in the settings.

## Android TV

It's the same download as for phones and tablets: the one APK installs on Android TV, Google TV and Fire TV too. It sees that it's on a TV each time it starts and changes to suit, and on phones and tablets it stays as it is.

- **TV layout:** the floating glass dock with the time between the buttons, inside the TV's safe area (5 % from the edges), and centre buttons sized for the sofa.
- **Remote:** the focused button lifts and glows, as on Apple TV; the dock buttons get a glass ring. OK plays and pauses when the controls are hidden, left and right go back and forward 10 s (also on the focused time bar), any other key brings the controls up, and Back closes them before leaving. The panels (Subtitles, Audio, Speed) work with the arrows and OK.
- **Skip intro:** OK does what the Skip button says (skip, undo, cancel) while it shows.
- **Pause screen:** OK plays, Back or the arrows bring the controls back.
- **Info button:** shows the details screen (logo, ratings, summary, cast) right away, while playing or paused; press it again, Back or an arrow to close it.
- **Picture:** the zoom button opens the picture panel (zoom, fit, fill, stretch, shapes), all usable with the remote.
- **Sound:** Dolby Digital Plus, TrueHD (Atmos) and DTS go out undecoded over HDMI to a TV, soundbar or receiver that takes them (passthrough, shown in the media info). The fixes for a tablet's built-in speakers aren't used.
- **Dolby Vision:** played as Dolby Vision when the TV box and the TV support it; converted to HDR10+ only when they don't.
- **Frame rate:** the TV is switched to the video's frame rate (24 Hz for films), on by default on TVs (*Frame rate matching* in the settings).
- **Resolution:** *Match the resolution too* also switches the TV to the resolution closest to the video's, from the modes the TV lists, so the TV upscales instead of the box (off by default).
- **Liquid Glass:** needs Android 13 or later; on slower TV boxes it can be turned off in the settings (drawn glass instead).
- **Touch-only items** (rotation, lock, picture in picture, the grip guard) aren't shown.

To install: download the APK from the latest release on the TV box (e.g. with the Downloader app), or send it with "Send files to TV", and open it. In NuvioTV, set the player to External and pick Prism Player.

## Installation
There is one APK for every device: the same `PrismPlayer-….apk` installs on Android phones and tablets and on Android TV, Google TV and Fire TV.

**Phone or tablet**
1. Open the **[Releases](../../releases/latest)** page and download `PrismPlayer-….apk`.
2. **If the official DV Player is installed, uninstall it first.** Builds of this fork are signed with a different key, so Android won't install them over the official app (uninstalling erases its settings).
3. Open the downloaded file. If Android asks, allow installing unknown apps.

**Android TV, Google TV or Fire TV**
1. Get the same APK onto the TV: in the **Downloader** app, enter `https://github.com/avikshith2609/NCP-Nuvio-Companion-Player-/releases/latest/download/PrismPlayer.apk` (always the newest version), or send it from your phone with *Send files to TV*.
2. Open it. If the TV asks, allow the app you opened it with to install unknown apps.

Updates are installed the same way, over the previous version, on any device.

**With Nuvio:** in Nuvio's player settings (NuvioTV on a TV), set the player to External and pick **Prism Player**.

Prism Player installs next to Just Player, it does not replace it. On the home screen and in app lists it shows up as **Prism Player**.

## Usage with Emby, Jellyfin, Plex, Stremio and other apps
1. In the app settings (Emby, Jellyfin, Plex, Stremio…) choose to play videos with an **external player**. With Emby, Jellyfin and Plex also enable *Direct Play*, so the original file is streamed without transcoding.
2. When you start a movie, pick **Prism Player**.

## Settings
Start a video, tap the screen and **long press** the ⚙️ gear icon at the bottom right. At the end of the list:
- **Convert Dolby Vision profile 7 to 8.1**: enabled by default on devices that support profile 8 but not profile 7. The device capabilities are shown below it.
- **Convert Dolby Vision to HDR10+ (experimental)**: enabled by default on devices with HDR10+ but without Dolby Vision; takes precedence over the profile 8.1 conversion.
- **Show media info with the controls** (on by default): see [Media info](#media-info).
- **Virtual surround for headphones**: see [Audio](#71-virtual-surround-for-headphones).
- **Dolby Vision diagnostics**: when enabled, every pause of a Dolby Vision video shows the decoder in use, the mode (Dolby Vision, HDR10+ or HDR10) and how many RPUs were converted.

## Limitations
- Single-track Dolby Vision profile 7 only (base layer + enhancement layer + RPU in one track, as in MakeMKV remuxes). Dual-track files are not supported.
- Progressive files/streams (MKV, MP4, TS); not HLS/DASH. Encrypted content is not converted.
- A device with a Dolby Vision profile 8 decoder is required; otherwise the video plays as HDR10.
- AI upscaling needs a recent GPU for 1080p sources (it runs a neural network on every frame); Dolby Vision and HDR10+ aren't upscaled (their scene-by-scene metadata would be lost on the GPU path), nor is 4K.
- Picture adjustments work on SDR video only; HDR and Dolby Vision play unadjusted. Ambient light is softest on Android 12 and later (blurred by the system).
- On the built-in speakers multichannel audio is played as a stereo mix made by the device's decoder.
- Subtitle position and size apply to text subtitles (SRT, ASS, WebVTT, TTML…); image subtitles (PGS, VobSub) keep their own place. Right after the delay is changed or after a seek, the subtitle on screen can be missed until the next one.

Tested on: Lenovo Tab P12 Pro (Snapdragon 870, Dolby Vision) and Google Pixel 8 Pro (HDR10+). To report how the original DV Player works on your device, use its [device report form](https://github.com/imperatore31/JustPlayerDV/issues/new?template=device_report.yml).

## Support the original project
Prism Player and DV Player are free and ad-free. If you find them useful, you can support the original developer with a donation of any amount on PayPal: **[paypal.me/imperatore31](https://paypal.me/imperatore31)**.

---

## Credits & licenses

**Prism Player is licensed under the [GNU General Public License version 3](LICENSE)** because it includes code from Nuvio (GPL-3.0). The code it is based on (Just Player and DV Player) stays available under its own terms, see below.

- **[Liquid Glass Android](https://github.com/QWEA0/liquid-glass-android)** by pandadog – MIT. Prism Player's glass lens shader (`LiquidGlassDrawable`) is adapted from its `GlassLensRenderer`: the rounded box SDF, the refraction profile, the colour dispersion, the vibrancy curve and the rim light. MIT licence: Copyright (c) 2025-2026 pandadog; permission is hereby granted, free of charge, to any person obtaining a copy of this software, to deal in the software without restriction, subject to including this notice; the software is provided "as is", without warranty of any kind.
- **[FSRCNNX](https://github.com/igv/FSRCNN-TensorFlow)** by igv – LGPL-3.0 (the shader files say so). `FSRCNNX_x2_8-0-4-1.glsl` and `FSRCNNX_x2_16-0-4-1.glsl` from its release 1.1 ship unchanged in `app/src/main/assets/upscale` and are loaded at run time, so they can be replaced; the LGPL text is next to them (`LICENSE-FSRCNNX.txt`).
- **[Anime4K](https://github.com/bloc97/Anime4K)** by bloc97 – MIT. `Anime4K_Restore_CNN_M.glsl`, `Anime4K_Upscale_CNN_x2_M.glsl` and `Anime4K_Upscale_CNN_x2_VL.glsl` ship unchanged in `app/src/main/assets/upscale`, with the licence (`LICENSE-Anime4K.txt`).
- **[Ambient light for YouTube](https://github.com/WesselKroos/youtube-ambilight)** by Wessel Kroos – MIT. Prism Player's ambient light follows its approach (a small, softened copy of the frame projected out past the picture, with an eased fade and a little extra colour); no code is taken from it.
- **[Nuvio](https://github.com/NuvioMedia/NuvioMobile)** by the Nuvio authors – GPL-3.0. Subtitle **Auto sync** is Nuvio's AutoSync engine (`app/src/main/java/com/nuvio/`, see the [NOTICE](app/src/main/java/com/nuvio/NOTICE.md) there for the files and the changes made for Prism Player). The skip intro/recap/credits times and the subtitles come from Nuvio when it opens a video in Prism Player.
- **[Just+ Player](https://github.com/just-plus-player/just-plus-player)** – Unlicense (public domain). The skip lookup and rules in `app/src/main/java/com/brouken/player/skip/` (SegmentFinder's sources and voting, SkipManager, SegmentAdjuster) the network folders (SMB, WebDAV, DLNA, TorrServer, their discovery, saved places and Favorites) and watch together (`together/`) are ported from it; the skip modes, Undo, the offset, the time bar marks and the Playlist API follow its design and docs.
- **[DV Player](https://github.com/imperatore31/JustPlayerDV)** by imperatore31 – the base of this fork.
- **[Just (Video) Player](https://github.com/moneytoo/Player)** by Marcel Dopita – [Unlicense](LICENSE-UNLICENSE-just-player). DV Player is based on Just Player 0.219; see its page for the full list of player features.
- **[dovi_tool](https://github.com/quietvoid/dovi_tool)** by quietvoid – MIT License. The RPU code in `app/src/main/java/com/brouken/player/dovi/DoviRpu.java` is a Java port of parts of its `dolby_vision` crate and is tested against its reference files (`app/src/test`).
- **[hdr10plus_tool](https://github.com/quietvoid/hdr10plus_tool)** by quietvoid – MIT License. The HDR10+ code in `app/src/main/java/com/brouken/player/dovi/Hdr10PlusMetadata.java` is a Java port of parts of its `hdr10plus` crate and is tested against its reference files.
- **[AndroidX Media3](https://github.com/androidx/media)** – Apache License 2.0. FFmpeg audio decoders – LGPL.
- **MIT KEMAR HRTF measurements** by Bill Gardner and Keith Martin, MIT Media Lab, 1994 ("HRTF measurements of a KEMAR", JASA 97 (6), 1995) – free to use with attribution. The headphone virtual surround uses a processed copy (`app/src/main/assets/hrir_kemar.bin`, see [`tools/hrtf`](tools/hrtf)).
- The measured headphone profile (`app/src/main/assets/virtual_surround/`) was captured by the author of DV Player with the tools in [`tools/capture`](tools/capture).
- The code added by DV Player is released under the Unlicense, like Just Player, except for the parts derived from dovi_tool and hdr10plus_tool (MIT). The code added by Prism Player is GPL-3.0.

Dolby, Dolby Vision, Dolby Atmos and the double-D symbol are trademarks of Dolby Laboratories. HDR10+ is a trademark of HDR10+ Technologies, LLC. Prism Player and DV Player are not affiliated with or endorsed by Dolby Laboratories or by the author of Just Player.
