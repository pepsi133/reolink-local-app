# Requirements

Decided with the owner on 2026-12-21.

## Goal

An Android app that connects directly to the owner's Reolink cameras over the local network or a VPN.
The app uses no Reolink cloud and no server. The cameras will be blocked from the internet.

## Priority 1: build first

1. Live view of all added cameras: a grid of all cameras and a single-camera view.
   Three stream qualities: main (Clear), extern/third (Balanced), sub (Fluent).
2. Playback of recordings on the camera SD card: days that have recordings, the file list of a day,
   a 24-hour timeline, play and seek.
3. Download of a recording, or of a time range, to the phone as an MP4 file.

Added on 2026-12-23:

- Add several cameras in one step. The user selects cameras from a search in the local network or from typed
  addresses, and gives them one user and password. The login is typed, or it comes from a list of saved logins in the app.
  The app sends one login to each camera, and it never tries several logins on a camera by itself.

## Priority 2

4. Zoom and focus control on the cameras that support it.
5. A switch for the white light of a camera that has one. Added on 2026-12-23.
6. Icons for the reason of a recording, colors on the timeline, a filter by reason, and icons on the live picture
   while a camera detects something. Added on 2026-12-23.
7. Talk through the speaker of a camera, while the user holds a button. Added on 2026-12-23.
8. Full screen, zoom with two fingers and "Save a picture" in the single view. Added on 2026-12-25.
9. A record button in the single view that saves the live video to the phone. Added on 2026-12-25.
10. Playback speed, small pictures of the recordings, the clock of the camera with a button to set it, and the free
    space of the SD card. Added on 2026-12-25.
11. Buttons in the single view that turn a camera with a pan and tilt motor, and its saved positions. Added on 2026-12-25.
12. The day and night mode of the picture and the status light of a camera, on the edit screen. Added on 2026-12-25.

## Deferred

- Two-way audio with the doorbell. Talk exists since 2026-12-23 for cameras with a speaker, but it is not tested
  with the doorbell.
- Notifications. These will come later from the owner's own automations, not from this app.
- Other camera settings. The web interface of the cameras is the fallback.
- Battery-powered cameras. Not supported, and not planned.

## Constraints

- The app connects only to the camera addresses (IP or host name) that the user enters. It calls no other service, and it
  must work when the phone and the cameras have no internet access. The routing is the task of the phone and its VPN.
- The oldest supported version is Android 16. Compatibility with older versions is not needed.
- No server. A server on the LAN is acceptable only if a feature cannot work without it.
- Device addresses, UIDs, serials and credentials are user data. They never appear in the source code,
  the documentation or the tests. Use RFC 5737 addresses (for example `192.0.2.10`) as placeholders.
- Do not trigger sound on any camera during development: no talk, no quick reply, no siren.
- Write the new app clean-room. Use the documents in `docs/` as the specification. Do not copy code
  from the official app, from neolink (AGPL) or from reolinkapipy (GPL).
