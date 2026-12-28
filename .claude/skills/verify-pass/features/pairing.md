# Pairing

The two devices meet once, and only talk to each other from then on.

## What belongs to it

- The Mac shows a QR code and four digits. Both work once and for two minutes.
- A wrong code makes a new one. After three, only the QR code is left until the popup is opened again.
- Permissions are asked after it: notifications and the background on the phone.
- Forget on either device undoes it.

## How somebody gets there

- Mac: the popup opens by itself the first time, later with a click on the icon. After Forget it shows the code again.
- Phone: scan, the first screen. Or "Type the code".

## Checking it

- `check/both`: a wrong code, the right one, the QR code, a stranger's Mac, forgetting, with both real codebases.
- `check/both` also makes 150 keys on the Mac first. About one in a hundred files comes back from macOS without its key, and Pass has to make another. `made again` says how many.
- `phone/link` tests: used codes, three wrong ones, somebody who only pretends to know the secret, a stranger, a guest who sends.
- Phone: `and the phone's keyboard by itself`, `says that a code is wrong`, `the right code pairs`, `asks for notifications`, `explains the background permission`, `forgetting goes back to scanning`, `a Mac cannot pair while the app is closed`. Pictures: `scan`, `code`, `code-wrong`, `code-light`, `ask-background`.
- Mac: `it shows the pairing screen by itself`, `a wrong code makes a new one`, `the right one pairs`, `forgetting shows a new code`. Pictures: `first-run`, `pair`, `pair-wrong`, `pair-closed`.

## What goes wrong

- The emulator's camera shows nothing, so the check types. With `-camera-back virtualscene` it looks into a made up room, which shows that the camera works, but makes the emulator so slow that Android stops its own apps.

Only on the real devices: scanning with the camera.
