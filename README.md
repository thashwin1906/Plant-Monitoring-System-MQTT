# Plant Monitoring System (MQTT, Android)

An Android app that receives live plant signal values over MQTT and shows them as a paged grid of 150 signals (20 per page). Tap a square to open a liquid-style gauge with warning and alarm limits, a live trend and a 24-hour history stored on the phone.

## Features
- MQTT subscription only to the signals on the current page
- Paged grid, group filters and search
- Animated tank, thermometer, dial and lamp gauges
- Warning and alarm colours
- Local SQLite history, sampled every 10 seconds, purged after 24 hours
- Browser simulator (`plant-simulator.html`) for testing without a plant

## Topic format
Each signal is published to `thashwin/plant/<TAG>` as JSON:

```json
{"v": 42.1, "q": "good", "ts": 1763900000000} 