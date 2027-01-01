# OpenFileBot VR

A personal cinema for Meta Quest. It plays the same films and music as `googlebook-openfilebot`, found
and unlocked the same way: streamed through `foc-cache`, kept on the headset if you want them, and
played with no network once they are.

You are who your wallet says you are. Use the one on your phone by scanning a code, or make one on the
headset and send it unlock tokens.


[docs/06-DEVICE-TESTS.md](docs/06-DEVICE-TESTS.md) is the way through the first session with a headset.

## Building

CI builds it on push (see `.github/workflows/android.yml`). To build and run the tests elsewhere,
use JDK 21, Android platform 37.2, NDK 29 and Rust with `aarch64-linux-android`.
Gradle resolves `io.github.haven-hvn:foc-cache:0.12.0` from Maven Central. No local publish is needed.

Copy `local.properties.example` to `local.properties`. Every key is optional. Two matter:

| Key | CI name | Without it |
|---|---|---|
| `wallet.projectId` | secret `WALLET_PROJECT_ID` | Signing in with a phone is off, and says so. A wallet made on the headset still works |
| `haven.aol.canisterId` | variable `HAVEN_AOL_CANISTER_ID` | Nothing locked can open. CI fills in the public one |

## Where things are

| | |
|---|---|
| `app/scene` | The theatre, the screen, the surfaces, the hands. The only code that knows the Spatial SDK |
| `app/watch` | Watching, from pressing a picture to leaving it. The only code that touches the player |
| `app/model`, `app/ui` | What is on show, everything that can be done, and what each surface looks like |
| `core-viewing` | Everything that can be reasoned about without a headset: placement, format detection, gestures, light. Most tests are here |
| `core-handoff` | The code a phone reads, and the page the headset serves for it |
| `core-look` | Colours, type, icons, controls |
| other `core-*` | Copied: index, unlock, cache, player, library |

## Theatres

You watch inside a GLB model (glTF 2.0), or in Void. Two come with the app, in
`app/src/main/assets/theatres` (stored with Git LFS: run `git lfs pull` after cloning). Any GLB NFT your
wallet holds is offered beside them, from the networks switched on in *Settings, Access*.

A model made for this has a node named `PigeonScreenCenter` at the middle of its screen, its origin at
the middle seat, and metres for units. Without the node, a screen is put where the bundled theatres have
theirs. The file must be self-contained, under 256 MB, and need no extension such as Draco compression.

NFTs are listed by Blockscout. Optimism's open explorer turns apps away, so set
`evm.nft.optimism=https://api.blockscout.com/10?apikey=…` in `local.properties` to search it.

## What leaves the headset

- To the Arkiv index: a request for the public list of uploads.
- To storage providers: which pieces are fetched.
- To public blockchain nodes: your wallet's address and the tokens it is checked for.
- To NFT indexers (Blockscout), for each network that is on: your wallet's address.
- To whoever hosts a theatre NFT's file (its own server, ipfs.io or arweave.net): a request for it.
- To the unlock service: a signed request, for what you open.
- To the WalletConnect relay: only if you use a phone's wallet.
- On your own Wi-Fi: one page with the code on it, only while a code is on show, behind four random
  characters.

What you watch, keep, like and list stays on the headset. There are no accounts, analytics or ads.
