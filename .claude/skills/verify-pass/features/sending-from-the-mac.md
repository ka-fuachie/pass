# Sending from the Mac

## What belongs to it

- Text, links, files, folders and copied images. Several files are one item. `.DS_Store` is left out, empty folders are not.
- Text never waits behind a file.
- A bar with percent and cancel, above the list and with an arrow up on its icon. What fails says why and can be retried or removed.
- Text over 200 KB goes as `Text.txt`.

## How somebody gets there

1. The clipboard line in the popup
2. ⌥⌘S from anywhere, with the popup closed
3. Dragging towards the top of the screen. The popup opens by itself, and all of it takes the drop
4. Pass in the Share menu

## Checking it

- `check/both`: a folder with awkward names, two files at once, 300 MB both ways, text during a movie, cancel.
- Mac, for 1: `the clipboard line shows what is copied`, `a copied file shows with its size`, `a copied picture shows`, each with `and sends it` or `and arrives`.
- For 2: `the shortcut sends without the popup`, `and does not open it`.
- For 3: `drag-top` a file, `drag-over-clipboard` a picture that is only made when it is dropped, as in a browser, `drag-over-list` a file, `drag-link` an address. Each is dropped somewhere else in the popup, because a part of it that takes no drops was a bug once. The pictures are of the moment before the drop.
- For 3, the other way round: `dragging nothing does not open the popup`, a selection on the desktop up to the top.
- For 3, out of the Dock: `a file from the Dock opens the popup and is sent`, a real drag from the Downloads stack. `dock:` in the log says what another app could see of it. Picture: `drag-dock`.
- For 4: `a file from the Share menu`, `a page from the Share menu`.
- Pictures without use: `clip-file`, `clip-none`, `sending`, `failed`, `drop`, `drop-over`, and some of them again as `light-`. `around-light` and `around-dark` have the shadow and something behind the glass.

## What goes wrong

- A drag needs the mouse, so nothing else may move it at the same time.

Only on the real devices: dragging out of Finder, Safari and Chrome themselves, and how the glass looks next to the Wi-Fi menu.
