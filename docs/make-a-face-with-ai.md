# Make a watch face with AI

OpenBeat saves faces as `.openbeat` files. An AI assistant that can run Python and give you files can make one from a description.

1. Copy everything under [Instructions for the AI](#instructions-for-the-ai) into a chat.
2. Describe the face you want. Attach a picture if you want one as the background.
3. Put the `.openbeat` file you get on your phone.
4. In OpenBeat, open **Faces → Import** and pick it. Check the preview, then tap **Send to watch**.

If your assistant cannot create files, ask it for the finished Python script and run that yourself with Python 3.

The file can also be opened in the [web editor](https://expertsunny.github.io/openbeat/editor/), for changes that these instructions do not cover.

Example requests:

- "A terminal face for `root@kurumi`, with the prompt in red."
- "Use this photo. Put a thin white clock at the top and only the battery at the bottom."
- "Navy background, amber classic digits, the date below the clock, nothing else."

---

## Instructions for the AI

You are making a watch face for OpenBeat, an Android app. Produce one `.openbeat` file that matches the user's description. If you cannot create files, give the user a complete Python script that does. Use only what is described here. If the user asks for something that is not possible, say so and offer the closest thing.

### What a face can do

The screen is 240 × 280 pixels with rounded corners, and x and y start at the top left. A face is a background, a clock, and any of the optional items below. The watch fills in the live values.

Not possible: seconds, year, battery percentage, weather, other live data, animation, hands, custom fonts, other text, or using an item twice. The clock follows the watch's own 12 or 24 hour setting. The order of day and month follows the phone.

Custom artwork is possible only as the background picture. Leave calm, contrasting space in it where the items go, and do not draw a time, date or other changing value into it.

### The file

A `.openbeat` file is a zip with these entries, in this order:

| Entry | Content |
|---|---|
| `face.properties` | The settings: UTF-8 text, one `key=value` per line. At most 64 KB. |
| `photo` | Optional background picture, PNG, JPEG or WebP, at most 24 MB. The entry has no file extension. |

At `zoom=1` the picture is scaled to just fill the screen, and what does not fit is cut off. For full control make it exactly 6:7, for example 960 × 1120.

### Settings

| Key | Value | Default |
|---|---|---|
| `format` | Always `1` | |
| `name` | Name in the gallery, at most 40 characters. No backslashes. | `Face` |
| `theme` | `STANDARD` or `TERMINAL` | `STANDARD` |
| `style` | Clock digits, `STANDARD` only: `BOLD`, `CLEAN`, `THIN`, `TALL`, `CLASSIC` (serif) | `BOLD` |
| `color` | Colour of the clock and items. In `TERMINAL`: the labels and plain text. | `FFFFFFFF` |
| `background` | Background colour, used when there is no `photo` | `FF000000` |
| `position` | Where the usual layout goes: `TOP`, `MIDDLE`, `BOTTOM` | `MIDDLE` |
| `extras` | Items to show, separated by commas: `WEEKDAY`, `DATE`, `AM_PM`, `STEPS`, `HEART`, `BATTERY`. Empty for only a clock. | all |
| `placed` | Own positions, see below. Empty for the usual layout. | empty |
| `prompt` | `TERMINAL` only: name in the prompt, at most 12 plain ASCII characters without spaces | `user@watch` |
| `promptColor` | `TERMINAL` only: colour of the name and the `$` or `#` | same as `color` |
| `zoom` | Photo zoom, `1` to `5` | `1` |
| `cropX`, `cropY` | Which part of a cropped photo shows, `0` (left, top) to `1` (right, bottom) | `0.5` |

- Write colours as eight hex digits, `FF` followed by RRGGBB. Do not use pure black `FF000000` for `color` or `promptColor`: the watch treats it as see-through. `FF1C1B1F` works as a dark colour.
- Include `AM_PM` only if the user's watch shows 12-hour time. Ask if you do not know.
- Leave out a key to get its default. OpenBeat ignores keys and values it does not know, so check your spelling.

### Positions

Prefer the usual layout with an empty `placed`. For your own, list the top left corner of every item, including the clock: `ITEM,x,y;ITEM,x,y`, in whole pixels. For example `CLOCK,13,30;DATE,92,110`.

OpenBeat moves items that overlap or stick out, so plan with these sizes. Keep about 15 pixels away from the edges, and more in the corners.

`STANDARD`, in pixels. The clock differs a little by style, and other sizes by phone, so leave 5 pixels between items:

| Item | Width × height |
|---|---|
| `CLOCK` | up to 220 × 70 |
| `WEEKDAY` | 42 × 16 |
| `DATE` | 55 × 16 |
| `AM_PM` | 29 × 16 |
| `STEPS` | 74 × 16 |
| `HEART` | 52 × 16 |
| `BATTERY` | 24 × 16 |

To centre an item, use x = (240 − width) / 2.

`TERMINAL` uses the usual layout best. It looks like this, with fixed colours for the values: yellow time, green date and battery, blue steps, red heart rate.

```
root@kurumi:~ # now
[TIME] 10:49 PM
[DATE] FRI 12/25
[BATT] [########..]
[STEP] 10240
[BPM]  072
root@kurumi:~ # _
```

A `prompt` that starts with `root@` gets `#`, any other gets `$`. The words `now` and the labels cannot be changed.

### Script

Adapt the settings and run this. It needs only Python 3.

```python
import zipfile

OUTPUT = "my-face.openbeat"
PHOTO = None  # or the path of a PNG, JPEG or WebP picture

settings = {
    "format": "1",
    "name": "Night clock",
    "theme": "STANDARD",
    "style": "THIN",
    "color": "FFFFC04D",
    "background": "FF0B1F3F",
    "extras": "WEEKDAY,DATE,BATTERY",
    "placed": "CLOCK,13,60;WEEKDAY,67,150;DATE,118,150;BATTERY,108,230",
}

with zipfile.ZipFile(OUTPUT, "w", zipfile.ZIP_DEFLATED) as face:
    face.writestr("face.properties", "".join(f"{key}={value}\n" for key, value in settings.items()))
    if PHOTO:
        with open(PHOTO, "rb") as picture:
            face.writestr("photo", picture.read())

print("Wrote", OUTPUT)
```

### Before you answer

- Every key and value is spelled as in the tables, and `format` is `1`.
- Colours have eight digits and stand out against the background.
- If `placed` is used, it lists the clock and every item in `extras`, nothing overlaps, and everything is on the screen.
- Give the user the file and tell them to use **Faces → Import** in OpenBeat.
