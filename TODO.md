# To do

## Live heart rate with phone alerts

Not started. The commands below come from reading beatXP's code (`GloryFitBleConnectionImpl`)
and have not been tried on the watch.

What to build:

- [ ] Live view on the Heart rate page while measuring.
- [ ] Notification, or a louder alarm if chosen, when the rate goes above or below limits the user sets.
      It must stay there for a short time, so one bad reading does not trigger it.
- [ ] A way to avoid high alerts while walking or exercising.
- [ ] Monitoring in the background: a foreground service with its permanent notification.

Try on the watch first:

- [ ] Start measuring: `E5 11`. Stop: `E5 00`.
- [ ] Live readings: `E5 11 00 xx` already arrives unprompted. OpenBeat only logs it. Confirm that `xx` is the bpm.
- [ ] Maximum heart rate set on the watch: `50 05 <bpm>`. Does the watch then warn on its own?
- [ ] Battery drain of constant measuring, compared with a check every few minutes.

Limits to state in the app:

- No alerts when the watch is out of Bluetooth range or off the wrist.
- Not a medical device: it can miss things, and it only sees a high or low rate, not an irregular rhythm.

## Sleep

- [ ] Compare the first real night with what the watch shows (times, stages, and the day it is filed under).
      The format comes from beatXP's code and has never been checked with real data.

## Workouts

- [ ] Record a workout on the watch, then look at what it sends. It had none stored when checked.

## Watch face

- [x] First face on the real watch: plain black, 123 KB in 12 s, confirmed by the watch (2026-12-25).
- [ ] A photo face made in the app. One from the web editor with a full-screen picture works (2026-12-28).
- [x] The user looked at it on the watch and said it looks right.
- [ ] AM/PM mark (built in 0.4.1): look at it on the watch, also with the watch set to 24-hour time.
- [ ] Items dragged to other places (built in 0.5.0): look at one such face on the watch.
- [ ] Pinch to zoom a photo has never been tested.
- [x] Terminal style (0.6.0): on the watch, and the user said it looks right (2026-12-25).
- [ ] Find out which charge each of the five battery levels stands for.
- [x] Import on the phone, and the root@kurumi face on the watch: the user said both work (0.8.0, 2026-12-25).
- [ ] Export, duplicate, rename and delete: only tried on the emulator so far.
- [x] A face from the web editor (0.9.0): imported on the phone, and the user said it looks right on the watch (2026-12-28).
- [ ] A web editor face whose live parts overlap: look at one on the watch.
- [ ] Animated faces: beatXP's face builder has none. Ask whether any built-in or store face moves.
