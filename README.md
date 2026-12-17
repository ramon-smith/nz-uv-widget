# NZ UV widget

An Android home-screen widget that shows the latest **measured** UV index from a NIWA UV monitoring station in New Zealand, coloured by UV category.

- **Stations:** Leigh (Auckland), Paraparaumu, Christchurch, Lauder (Central Otago), Invercargill. You choose a station for each widget.
- **1×1:** an app-icon-sized tile with the UVI, and the reading time underneath like an app label.
- **2×2 and larger:** the whole widget is the category colour, with the value, time, category and station.
- **Colours:** the WHO UV category colours that NIWA uses. Low is green, Moderate yellow, High orange, Very high red and Extreme purple.
- **Settings:** opened when you add the widget or tap it. Pick the station, and how often to check (15 min to 3 h; 15 min is Android's minimum for background work). There are no checks overnight (21:00–06:00).

## How it works

NIWA publishes the readings only as a chart image, with a line such as `At 17:30(NZDT) UVI = 1.8` at the top. To use as little data as possible, the app reads only that line:

1. It sends a `Range: bytes=2488-8191` request with `If-Modified-Since`. Usually the answer is `304 Not Modified`; otherwise about 5.7 KB of compressed image data arrives. If the image layout has changed, it falls back to downloading the whole file.
2. It decompresses just the first 37 pixel rows and undoes the PNG row filters (`UviDecoder.kt`).
3. It separates rows 24–36 into glyphs and matches each one against small greyscale templates (`GlyphTemplates.kt`).
   - A 3 and an 8 are told apart by the left stroke an 8 has.
   - A colon and a full stop are told apart by shape.
   - The time and value are found by their position in the line.
4. It checks that the text colour agrees with the value's UV category. If anything doesn't match, the reading is rejected rather than guessed; the widget keeps the last good value and says "Can't read".

Background checks use WorkManager (`UvWorker.kt`). The widget is a classic `RemoteViews` widget (`UvWidget.kt`).

## Build and install

Open the project in Android Studio (Kotlin, minSdk 26), or from the command line run:

```sh
./gradlew :app:installDebug
```

The app has no launcher screen. In Android Studio, set Run → Edit Configurations → Launch to **Nothing**. Then long-press the home screen → Widgets → **UV Index**.

On Samsung phones, set Settings → Apps → UV Index → Battery to **Unrestricted**, or One UI may hold back the background checks.

## Glyph templates

`tools/uvi_glyph_templates.json` holds the digit templates (coverage values 0–1, 13 rows high). After changing it, regenerate the Kotlin file:

```sh
python3 tools/gen_templates.py
```

There is no real "6" template yet. Until one is captured, the app uses the "9" template turned 180°.

## Tests

```sh
./gradlew :app:testDebugUnitTest
```

Most decoder tests read real NIWA chart images from `app/src/test/resources/images/`. These are **not in the repository** (see below), and without them those tests are skipped. To run them, save images of each site from `https://niwa.co.nz/static/uv-data/uvi_today/uvi_today_<site>.png` with names like `leigh_20261217_1730.png`. Then set the expected readings in `UviDecoderTest.kt` to the values shown in your images.

## Data source and terms

The UV data comes from NIWA, now part of Earth Sciences New Zealand. NIWA states the data is **for personal use only**, and must not be repackaged or sold. This project contains no NIWA readings or chart images. The only exception is the glyph templates: small greyscale shapes of the digits, cut from the chart's text font. The app fetches the public image on the user's own phone, for their own use. Respect NIWA's terms if you use or adapt it.

This project is not affiliated with or endorsed by NIWA or Earth Sciences New Zealand.

## Licence

GPL-3.0. See [LICENSE](LICENSE).
