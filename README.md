# Pass

Sends text, links, files, folders and copied images between one Mac and one Android phone, over the network they share. It works best on the phone's own hotspot. Nothing goes through a server, and nothing is sent unless you send it.

## Install

**Phone**, Android 11 or later: open [the newest release](https://github.com/ka-fuachie/pass/releases/latest) on the phone and install `pass-phone.apk`.

**Mac**, macOS 15 or later on Apple silicon. In Terminal, also to update it:

```sh
curl -fsSL https://raw.githubusercontent.com/ka-fuachie/pass/main/release/install-mac.sh | bash
```

It is signed, but not by Apple, which costs money. That is why a copy downloaded with a browser does not open, and this one does.

Then click Pass in the menu bar, open Pass on the phone, and scan the code or type its four digits.

## Use

From the Mac: drag something towards the top of the screen, press ⌥⌘S to send what is copied, or pick Pass in the Share menu.

From the phone: share to your Mac from any app, pick "Send to Mac" on selected text, or add "Send clipboard" to the quick settings.

Text and copied images are ready to paste on the other side. Links open on the Mac, and come as a notification on the phone. Files go to Downloads. When the other device is away, things wait and go by themselves.

## Security

Both devices make their own key, and pairing makes them remember each other's. After that they only talk to each other, encrypted. [How they talk](docs/protocol.md) has the details.

## Build

- `phone/gradlew -p phone :app:assembleDebug` for the phone
- `mac/build.sh` for the Mac, with Xcode or its command line tools

[AGENTS.md](AGENTS.md) says where things are and how to check a change. Releases are signed with the owner's key, which is in the repo's secrets and nowhere in the code.

The phone app uses [Google Sans Flex](phone/app/google-sans-flex-license.txt) and icons from [Lucide](https://lucide.dev).
