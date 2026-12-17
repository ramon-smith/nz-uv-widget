# NZ UV widget

An Android home-screen widget that shows the latest **measured** UV index from a NIWA UV monitoring station in New Zealand, coloured by UV category. Made because I like to know how badly im being aged and mutated by our weak ozone layer. In summer, 40% higher UV readings than the northern hemisphere's equivalent summer. 
But why are you here, I'm shocked anyone else cares about up to date UV index numbers.

- **Stations:** Leigh (Auckland), Paraparaumu, Christchurch, Lauder (Central Otago), Invercargill. You choose a station for each widget.
- **Colours:** the WHO UV category colours that NIWA uses. Low is green, Moderate yellow, High orange, Very high red and Extreme purple.

## How it works

Niwa's free API publishes UVI readings as forcast online. Live data is reported as a chart image, with a line such as `At 17:30(NZDT) UVI = 1.8` at the top. To use as little data as possible, the app reads only that line:
It separates rows 24–36 into glyphs and matches each one against small greyscale templates 

## Build and install

Open the project in Android Studio (Kotlin, minSdk 26), or from the command line run:

```sh
./gradlew :app:installDebug
```
Tested only on Samsung S23 FE.
I'll publish an apk if anyone requests it.

The app has no launcher screen. In Android Studio, set Run → Edit Configurations → Launch to **Nothing**. Then long-press the home screen → Widgets → **UV Index**.

On Samsung phones, set Settings → Apps → UV Index → Battery to **Unrestricted**, or One UI may hold back the background checks.

## Glyph templates

`tools/uvi_glyph_templates.json` holds the digit templates (coverage values 0–1, 13 rows high). After changing it, regenerate the Kotlin file:

```sh
python3 tools/gen_templates.py
```

## Tests

```sh
./gradlew :app:testDebugUnitTest
```

Most decoder tests read real NIWA chart images from `app/src/test/resources/images/`. These are **not in the repository** (see below), and without them those tests are skipped. To run them, save images of each site from `https://niwa.co.nz/static/uv-data/uvi_today/uvi_today_<site>.png` with names like `leigh_20261217_1730.png`. Then set the expected readings in `UviDecoderTest.kt` to the values shown in your images.

## Data source and terms

The UV data comes from NIWA, now part of Earth Sciences New Zealand. NIWA states the data is **for personal use only**, and must not be repackaged or sold. This project contains no NIWA readings or chart images. The app fetches the public image on the user's own phone, for their own use. Respect NIWA's terms if you use or adapt it.

This project is not affiliated with or endorsed by NIWA, Earth Sciences New Zealand, or even Myself.
Peace.

## Licence

GPL-3.0. See [LICENSE](LICENSE).
