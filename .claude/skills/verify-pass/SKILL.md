---
name: verify-pass
description: Prove that a change to Pass works in the real apps, on an Android emulator and on a Mac, both at GitHub. Use it for every bug before it is fixed, for every change to phone, mac or the protocol before it is merged, and when somebody asks whether something in Pass works.
---

# Seeing Pass work

Unit tests show that the connection follows its rules. This shows that a file dropped on the Mac is on the phone, the way it goes for the person who uses it. There is no phone or Mac here, so GitHub has them.

A bug is seen going wrong first and going right after, with the same steps. Something new is done once from the start to the end, through every way there is to it.

## Which feature

Find what changed in [features/README.md](features/README.md) and read its page first. It says how somebody gets there, what is pressed, what must be true on the other device at the end, and what nobody can see at GitHub.

## Launch

Push the branch. That is all:

| Workflow | Starts when this changes | What it does | Takes |
| --- | --- | --- | --- |
| `phone` | `phone`, `check/phone` | tests `phone/link`, builds the app, and uses it on an emulator against a pretend Mac | 8 minutes |
| `mac` | `mac`, `check/both`, `check/mac`, `phone/link` | builds the app, takes a picture of every state, runs the phone's connection against the Mac's, and uses the app against the phone's real connection code | 6 minutes, and up to an hour of waiting for a free Mac |

```sh
api=https://api.github.com/repos/ka-fuachie/pass
curl -s "$api/actions/workflows/phone.yml/runs?branch=$branch&per_page=1" | jq '.workflow_runs[0] | {id, status, conclusion, head_sha}'
curl -s "$api/actions/runs/$run/jobs" | jq -r '.jobs[] | "\(.id) \(.name) \(.conclusion)"'
curl -sL "$api/actions/jobs/$job/logs" | grep -E ' (ok|FAIL) | {3}'
```

On a computer of your own: `check/phone/run.sh` with an emulator running, `check/both/run.sh` and `check/mac/run.sh` on a Mac. Each says at the top what it needs. They start from nothing, with a key and a list of their own, and never touch the Pass somebody uses, except that both want port 47811.

## Doctor

Before believing a failure, see whether the run was worth anything:

- `The job was not acquired by Runner` or `cancelled`: no Mac was free. Nothing was tested. Push again.
- On the phone, `ok   shows the scanner` comes first. Without it the app did not start, and nothing after it means anything. Look for `AndroidRuntime` in `log.txt`.
- On the Mac, `ok   it shows the pairing screen by itself`. `trusted: false` in a failure means that macOS did not let the check press anything.
- `from.txt` with the pictures says which commit they are of.
- Run it once more before believing one failure. Twice the same is real.

## Drive

`check/phone/Phone.kt` and `check/mac/Mac.kt` read like a list of what a person does. Add steps where they belong. Both press things by the name a screen reader says, never by place, so a button without a name is a bug too. When a name is not found, the failure lists the ones there are.

| | Phone | Mac |
| --- | --- | --- |
| press | `press("Settings")` | `press("Settings")`, `press("Pass, ")` is the icon in the menu bar |
| see | `sees("Connected")` | `sees("Connected")` |
| the other device | `mac.text("hi")`, `mac.files(...)`, `mac.take()` | `phone.send(...)`, `phone.next()` |
| share | `shell("am start -a android.intent.action.SEND ...")` | `hands("share", path)` |
| drag | | `hands("drag", path, x, y, picture)`, a real drag with the mouse |
| picture | `shot("name")` | `shot("name")` |
| look | `night(true)`, and `night(false)` for light | `hands("look", "dark")` or `"light"` |
| film | `val film = Film("name")`, then `film.end()` | `val film = Film("name", seconds)`, then `film.end()` |

## Evidence

```sh
git fetch origin screens-phone && git archive origin/screens-phone shots | tar x    # or screens-mac
```

Look at every picture and film that has to do with the change, and compare it with the design. The films are `pairing`, `arriving`, `both`, `folder`, `sending` and `waiting` on the phone, and `clipboard`, `arriving` and `dragging` on the Mac. They show what a picture cannot: flicker, something that shows for a moment, a step that takes too long. For something new, send the owner the pictures and the film of it. A line that says `ok` is not enough when it is about how something looks.

What counts as proof:

- It was done the way somebody does it, and what came of it was checked on the **other** device: the bytes of the file, the text on the clipboard.
- Every way to a feature that its page lists was used, or is named as not checked. One way does not prove another. A drag and the shortcut share little code.
- For a bug: the same steps fail without the change. Say which run that was.

The pictures stay until the next run, and the logs at GitHub for longer.

## Cleanup

GitHub throws the phone and the Mac away. On your own computer the checks end what they started and keep `shots/`.

## Rules

- Never make a check easier so that it passes. When it is wrong, say why in the commit.
- When a page here is wrong or misses something, correct it together with the change. A new feature gets a page, and its steps in `Phone.kt` or `Mac.kt`.
- What cannot be seen at GitHub is on each page under "Only on the real devices". Say it in place of claiming it.
- Pictures and logs are public.
