### What's new
- **Subtitles above the dock** while the controls show (they were hidden behind it).
- **Skip button** centred just above the dock.
- **Media info:** Source and Range share a line when they fit.
- **Brightness and volume from the device:** swiping up and down no longer changes them (can be turned back on in the settings).
- **New look for seeking:** double tap shows a round disc with the amount (+20 s); swiping shows +0:15 and where you are, in the same style as the rest of the player.
- **Time in the dock (tablets):** the time bar runs the full width, and the time sits in the middle of the button row with the time the video ends.
- **Skip intro, recap and credits from Nuvio:** with *Send Intro and Outro Timestamps* on in Nuvio's external player settings, a Skip button shows while the intro, recap or credits play. Optional automatic skipping in the settings.
- **Subtitle frame-rate fix by frame rate:** the Subtitles panel now asks which frame rate the subtitles were made for (As video, 23.976, 24 or 25 fps), based on the video's own frame rate, instead of a percentage.
- **Media info:** the HDR row is now **Range** (SDR, HDR10, HDR10+, Dolby Vision…).
- **English subtitles by themselves:** when a video starts, an English subtitle is turned on, SRT first (regular before SDH, forced and commentary tracks last). A subtitle you pick is kept for that video. Can be turned off in the settings.
- **Subtitles panel:** size, position and sync are now at the top; English tracks are listed first; add-on names like "[AIO Streams] Korean (AIO Streams)" are cleaned up. Position moves the subtitles down as well as up, the delay moves 0.05 s per tap (1 s when held).
- **Audio and Subtitles buttons:** separate buttons in the dock, each opening a clean panel right above it (no more menus opening at the screen edge or audio hidden behind the gear). The gear now opens the playback speed; hold it for all the settings.
- **Subtitle size, position and sync:** in the Subtitles panel, change the size (50–250%), move the subtitles up or down, and shift them by −60 to +60 s to match the audio. Automatic sync isn't included.
- **New controls for tablets:** everything you can tap is in a floating dock, lifted off the bottom edge and clear of the side edges where you hold the tablet. Touches that start at the very side edges are ignored, so a resting thumb no longer shows or hides the controls or nudges the brightness or volume. Round back 10 s, play/pause and forward 10 s buttons.
- **Clean title:** the release name becomes a title and year: "Dune Part One (2021)", or "Show Name · S01E02" for an episode.
- **Source in the media info:** e.g. "UHD Blu-ray Remux · MKV".
- **Media info:** tap the screen to see the resolution, frame rate, codec and bitrate of the video, its HDR format (including Dolby Vision converted to profile 8.1 or to HDR10+) and the codec, channels and bitrate of the audio. The panel shows and hides with the controls. It replaces the HDR format label that appeared when a video started.
- **New name and icon:** the app now shows up as **NCP** (Nuvio Companion Player), with a new icon.
- **Centred dialogue on the built-in speakers:** 5.1 and 7.1 audio no longer leans to the left speakers. Dolby Digital Plus (E-AC-3) is mixed to stereo by the device's Dolby decoder, as for other apps; TrueHD, DTS and other audio decoded by the app is mixed to stereo by NCP, with the centre channel equally on both sides. Headphones, HDMI, Bluetooth and USB outputs still get every channel.
- **More reliable audio:** when the device audio decoder fails on a file (e.g. with some Dolby Digital Plus tracks), the video restarts by itself from the same point with the app's audio decoder, instead of stopping with an error.
- **Fixed:** Dolby Vision movies whose video track has a name (common in remuxes) did not start: loading stopped and the player went back to the play button. They play now.
- **Clear error messages:** when a video can't be read, a message with *Details* on the cause is shown, instead of stopping without a word.
- **More tolerant streaming:** longer waits for slow servers (30 seconds instead of 8), redirects between http and https followed.
- **7.1 virtual surround for headphones:** virtual speakers around you with any wired or Bluetooth headphones. Enable it in the settings, *Headphone virtual surround* section.
- *Dolby Vision profile 7 fallback* is greyed out while a Dolby Vision conversion is on (not needed).

### What it plays
- **Dolby Vision:** profile 7 (MEL/FEL, UHD Blu-ray remuxes) converted to profile 8.1 in real time; on devices with HDR10+ but no Dolby Vision, Dolby Vision played as HDR10+ (experimental).
- **Dolby Digital Plus (E-AC-3)**, including **Dolby Atmos** in E-AC-3, and Dolby Digital (AC-3): decoded by the device's Dolby decoder, with the app's decoder as a fallback. TrueHD and DTS are decoded by the app when the device can't.
