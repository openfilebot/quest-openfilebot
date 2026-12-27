# OpenFileBot VR

A personal cinema for Meta Quest. It plays the same films and music as `googlebook-openfilebot`, found
and unlocked the same way: streamed through `foc-cache`, kept on the headset if you want them, and
played with no network once they are.

You are who your wallet says you are. Use the one on your phone by scanning a code, or make one on the
headset and send it unlock tokens.

## What has never happened yet

**None of this has been compiled, tested or worn.** It was written on a machine where nothing may be
built or run and no network may be used. So:

- The first CI run is the first compile. Expect errors, most likely in `app/…/scene/`, where the Spatial
  SDK is called.
- A few SDK names could not be confirmed from the samples. They are looked up while the app runs, in one
  file, `scene/SdkByName.kt`, and each says in the log what it found.
- Sizes, distances, timings and light levels are starting values. They are in `Tuning.kt`, `scene/Pane.kt` and,
  for the halls themselves, `Hall` in `core-viewing`.

[docs/06-DEVICE-TESTS.md](docs/06-DEVICE-TESTS.md) is the way through the first session with a headset.

## Building

CI builds it: push, and read `.github/workflows/android.yml`. To build elsewhere you need JDK 17, Android
platform 37.2, NDK 29, Rust with `aarch64-linux-android`, and `foc-cache` 0.11.0 in `mavenLocal`
(published from `openfilebot/foc-local-first-android`).

Copy `local.properties.example` to `local.properties`. Every key is optional. Two matter:

| Key | CI name | Without it |
|---|---|---|
| `wallet.projectId` | secret `WALLET_PROJECT_ID` | Signing in with a phone is off, and says so. A wallet made on the headset still works |
| `haven.aol.canisterId` | variable `HAVEN_AOL_CANISTER_ID` | Nothing locked can open. CI fills in the public one |

## Where things are

| | |
|---|---|
| `app/scene` | The room, the screen, the surfaces, the hands. The only code that knows the Spatial SDK |
| `app/watch` | Watching, from pressing a picture to leaving it. The only code that touches the player |
| `app/model`, `app/ui` | What is on show, everything that can be done, and what each surface looks like |
| `core-viewing` | Everything that can be reasoned about without a headset: placement, format detection, gestures, light. Most tests are here |
| `core-handoff` | The code a phone reads, and the page the headset serves for it |
| `core-look` | Colours, type, icons, controls |
| other `core-*` | Copied: index, unlock, cache, player, library |

## What leaves the headset

- To the Arkiv index: a request for the public list of uploads.
- To storage providers: which pieces are fetched.
- To public blockchain nodes: your wallet's address and the tokens it is checked for.
- To the unlock service: a signed request, for what you open.
- To the WalletConnect relay: only if you use a phone's wallet.
- On your own Wi-Fi: one page with the code on it, only while a code is on show, behind four random
  characters.

What you watch, keep, like and list stays on the headset. There are no accounts, analytics or ads.
