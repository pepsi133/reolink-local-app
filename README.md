# reolink local app

Public project for local access to Reolink cameras: an Android app that connects directly to the
cameras over the LAN or a VPN, with no cloud and no server. See `VISIBILITY.md`.

## Screenshots

The camera pictures are blanked. The camera names and the addresses are examples or model names.

| Camera grid | Live view | Pan and tilt | Playback | Add several cameras |
|---|---|---|---|---|
| ![Camera grid](docs/screenshots/grid.png) | ![Live view with buttons for a picture, a recording and full screen, and with sound, light, talk, zoom and focus](docs/screenshots/live.png) | ![Live view of a camera that can turn, with arrow buttons and a saved position](docs/screenshots/pantilt.png) | ![Playback with timeline, filter and recordings](docs/screenshots/playback.png) | ![Form to add several cameras](docs/screenshots/bulk.png) |

Start with `docs/HANDOVER.md`. It holds the current status, the document map and the next steps.

| File | Content |
|---|---|
| `app/` | The Android app |
| `bc-client/` | Kotlin client for the camera protocol (TCP port 9000), with tests |
| `docs/HANDOVER.md` | Status, document map, next steps |
| `docs/requirements.md` | Goal, priorities, constraints |
| `docs/official-app/` | Static reverse engineering of the official Android app |
| `docs/protocol/` | BC protocol message catalog |
| `docs/research/` | Open-source and HTTP API research |
