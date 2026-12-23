# Official Reolink app: UI flows that the new app must cover

Source: a 2-minute screen recording of the official app (version 4.x, Android), made by the owner
on 2026-12-21. Camera names are omitted here. Frames are kept outside the repository.

## 1. Multi-camera grid (live)

- A vertical list or grid of live tiles, one per camera. Each tile shows "Connecting..." and then
  "Loading..." before the first frame.
- Tiles start one after another, not all at once. The first frames are low quality (sub stream)
  and blocky until a key frame arrives.
- Tapping a tile opens the single-camera live view.

## 2. Single-camera live view

- Header: camera name and the current bitrate in kbps (for example 2,000–14,000 kbps on the main stream).
- Header icons: grid switch, settings (gear), more (three dots). The doorbell also shows a bell/siren icon.
- Toolbar under the video, left to right: pause, mute (speaker), snapshot (camera), record to phone
  (video camera), stream quality (badge "High"/"Low"), full screen.
- Stream quality menu: **Clear / Balanced / Fluent**. These map to the main stream, the "balanced"
  (extern/third) stream, and the sub stream.
- Doorbell only: a large "Tap to Talk" button, "Quick Reply" (pre-recorded messages, including
  seasonal ones), and "Playback". Out of scope for now.
- Other cameras: "Clip" and "Playback" buttons.

## 3. Playback (SD card)

- Opened from the live view. The video area stays on top and the panel below shows:
  - a month selector (for example "2026-12") and a row of day numbers; days with recordings are active;
  - a calendar sheet (full month) with dots under days that have recordings;
  - a horizontal strip of recording clips (duration, start time) with thumbnails that load lazily;
  - a 24-hour timeline (00:00 to 24:00) with blue bars where recordings exist and a red cursor;
  - a list view of the day's clips (grid icon), each with duration and start time.
- "Loading video info..." appears while the app reads the day's file list, then "Start playback...".
- Player controls: play/pause, mute, snapshot, record, quality, full screen, 1x speed, delete,
  download, and jump back/forward 5 s.
- Tapping a clip starts it. Dragging the timeline seeks to a time.

## 4. Download a recording to the phone

- The download icon opens a "Download" screen: a range selector on a timeline with two handles
  (default range = the clip, for example 23 s), and a Download button with the quality badge ("Clear").
- The help text says: "The downloaded video length is set to a suitable length by default. You can
  also customize the video length (up to 120 seconds)." So the official app downloads a **time range
  of at most 120 s**, not a whole file.
- After download, the clip opens in the phone's video player (MP4).

## What this means for the new app

1. Live: grid plus single view, with three stream qualities.
2. Playback: day calendar (days with recordings), the day's file list, a 24-hour timeline, seek by time.
3. Download: a time range, saved as MP4. The 120 s limit is an official-app choice, not a
   protocol limit (see `docs/protocol/`).
