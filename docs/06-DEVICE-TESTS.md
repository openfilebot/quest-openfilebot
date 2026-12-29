# 6. Device tests

For the first person with the headset on. No knowledge of the code is needed. Do section A first: the rest
depends on it. "Log" means `adb logcat`.

**You need:** a Quest 3 or 3S, a phone with a wallet app that speaks WalletConnect, and a wallet holding a
token some upload asks for. For section D, films of each kind, named so you know which is which.

## A. Does it stand up?

| # | Do | Should happen |
|---|---|---|
| A1 | Start the app | Your room, dimmed a little, and one card: *Who's watching?* |
| A2 | Look in the log for `SdkByName` | One line for each unconfirmed name. Write down what each says |
| A3 | Point at the two doors | The one you point at turns amber |
| A4 | Press the Meta button, then again | The app comes back as it was |
| A5 | Look up, hold B | The card comes to where you are looking, inside a short blink |

If A2 says *not found*: sideways on the stick, the refresh rate, one-eye viewing or the tap in the hand is
missing. Find the real name in the SDK and replace the lookup in `scene/SdkByName.kt`.

## B. Coming in

| # | Do | Should happen |
|---|---|---|
| B1 | *Use my phone's wallet* | A code, and three ways to read it |
| B2 | *Fill the lenses*. Thumb on the sensor between the lenses, headset off, phone at one lens | The phone reads the code. Note how many tries |
| B3 | Open the short address on a phone on the same Wi-Fi | The same code, and a button that opens the wallet |
| B4 | Type a wrong code at that address ten times | The page is gone, also for the right code |
| B5 | Approve on the phone | Home, and the wall fills |
| B6 | Remove that wallet. *Make a wallet here* | An address, and three plain sentences about it |
| B7 | *Add unlock tokens*, choose a group, send less than it asks | *Have 1 of 10*, within about ten seconds |
| B8 | Send the rest | *You're in*, and that group's films open without a refresh |
| B9 | *The twelve words* | The headset's lock first, if it has one, then a two-second hold |
| B10 | Take the headset off while they show | They are hidden when you put it back on |
| B11 | Put the words into another wallet app | The same address |

## C. A film

| # | Do | Should happen |
|---|---|---|
| C1 | Press a picture | Lights fall. A ring only if it takes a moment. Then the film, never a black flash or a wrong shape |
| C2 | Phone wallet, a locked film never opened before | *One tap on your phone opens this*. Nothing reaches the phone until you press *Ask my phone* |
| C3 | Trigger at nothing | The bar. Gone again after three seconds if you leave it alone |
| C4 | Trigger twice | Pause: the lights come up and the bar appears. Twice again: play |
| C5 | Stick right, ten quick pushes | *+50 s*, and it lands there or a few seconds on. With *Precise seeking* on, exactly there |
| C6 | Stick up and down; grip and stick up and down | Size; volume. Each says what it did, once |
| C7 | Hold the trigger and move | The picture follows your hand, with an amber line around it |
| C8 | Leave half way. Open it again | Three seconds earlier, with *Start over* for a moment |
| C9 | Let one run out | The next one, counting down from eight. *Stay* stops it |
| C10 | While playing: Meta button; headset off; Wi-Fi off | It waits each time, and carries on by itself after |
| C11 | *Keep on headset*, wait, then turn Wi-Fi off and play it | It plays |
| C12 | Bare hands. Turn right round, wait for *The film is behind you*, pinch twice, press *Re-centre* | The bar comes up in front of you. The film arrives where you were looking, not lower. The same lying down, for the ceiling |
| C13 | Turn away again. Palm to your face, pinch and hold | The headset's own re-centre brings the film too |
| C14 | Keep one short film. Set *Room for films* to 4 GB and watch others to the end until it is passed | What you watched longest ago goes. The kept one stays, and so does what is playing. The bar in Storage stays inside its line |
| C15 | Watch a film to the end in many pieces, then pass the limit | Its space really comes back: `foc-cache` must remove every piece, not only the first |
| C16 | Keep a film whose listing is about to end. Refresh after it has | Still on the wall and in *Kept*, plays with Wi-Fi off. Its card says *No longer listed*, and removing it takes a long press |

## D. Every kind of film

One file of each. **Pass: right on first opening, with no help.** Then change it by hand in *Flat or all
around* and back.

| Kind | Eyes line up? | Edges fall off cleanly? |
|---|---|---|
| Flat | | |
| Flat 3D, side by side, half and full width | | |
| Flat 3D, top and bottom | | |
| 180° 3D | | |
| 180° | | |
| 360° | | |
| 360° 3D | | |
| Fisheye 3D, named for its lens (`MKX200`, `FISHEYE190`) | | |
| Fisheye 3D, no lens in its name | asks, and *Try fisheye* puts it right | |
| 2:1 flat, wide | asks *Does this look wrong?* | |

After a 180° film with *Nearness* changed, open a flat one: nothing of it may carry over.

Fisheye is drawn in a way no sample shows whole, so look closer. Turn your head along a door frame or a
horizon: it stays straight, right out to the edge. Then *Lens* one step up and down: it bends. *Watch it
without depth* shows one picture and not two. The log has a `SdkByName` line, *readable panel options*.

## E. Every posture

Hold B in each. **Pass: the picture is level for you and in the middle, every time.**

Sitting up · leaning back · lying flat · lying on your side · standing. In a theatre and in Void.

## F. Smooth and cool

| # | Do | Should happen |
|---|---|---|
| F1 | A slow sideways pan at 24, 30 and 60 fps | No stutter that repeats. The log says which rate was asked for |
| F2 | 30 minutes at each size in the requirements, §6 | No drops that last, no drift between lips and sound. Note heat and battery |
| F3 | Each bundled theatre, a colourful film | The screen sits in the arch, its colour falls on the theatre without flashing, and the theatre's own animation loops |
| F4 | Front, middle and back in each | You are seated on a floor, not above it or inside a chair, and Hollow Hill runs without drops |
| F5 | 50 quick skips on a film that is streaming | No freeze, no black, right place |
| F6 | An 8K fisheye film at 60 fps, ten minutes | No drops. This is the heaviest thing the app does |

## G. With hands only

Put the controllers away and do B1 to C11 again. **Pass: nothing is out of reach.** In a dark scene, rest
your hands in your lap for five minutes: nothing may happen.

## G2. In the dark, with tracking off and one controller

Turn headset tracking off (or turn the room lights off and choose to continue without tracking), keeping
one controller in your hand.

| # | Do | Should happen |
|---|---|---|
| G2.1 | Start the app | Opens straight into dark space without asking for tracking; a clean pointer disc shows where you aim |
| G2.2 | Point across the wall, push the stick up and down, press and hold a tile | Tiles light amber under the pointer, the wall scrolls smoothly, and a hold opens the item card |
| G2.3 | Lie back, look at the ceiling, hold B | Both the screen and the pointer re-centre onto the ceiling |
| G2.4 | Play a film, wait for the bar to close, then press trigger | While watching, no pointer dot or beam sits on the picture; trigger brings back the bar and the pointer |

## H. Numbers to settle

Write the better number next to each, then change it in `Tuning.kt`, `Pane.kt`, or `TheatreModel` in `core-viewing`.

- Is the bar too low, too near, in the way of the picture?
- Can you read the smallest text without leaning in?
- Does the double click come too early or too late?
- Front, middle, back: do they feel like seats?
- Is a theatre dark enough while playing, and light enough when paused?
- Does the picture move as far as your hand does?
- Does the theatre look lit by the film, or by a lamp that changes colour?

## If something is wrong

| You see | Look at |
|---|---|
| Surfaces are there but flat, not bent | `PaneRig.bend`. The SDK's panel animation may need the surface to be on show for longer first |
| The film is black but you hear it | `FilmScreen.make`: was `surfaceConsumer` called? Then `reveal`: was a first frame reported? |
| Only a fisheye film is black | `SdkByName.optionsOf`. If the log says *readable panel options: not found*, the dome is probably waiting for a picture that is never handed to it |
| Each eye sees both halves of a fisheye film | The stock unlit shader does not take the stereo setting. `FilmScreen.wrap` |
| A fisheye film is upside down or mirrored | u and v in `Fisheye.dome` |
| A fisheye film looks like a 180° one, bent | The log says *no dome for a fisheye film*, and why. `FilmScreen.wrap` |
| A surface cannot be pressed | `PadReader.over` against `PaneRig.takesPresses` |
| No theatre appears | The log says *a theatre was read but not drawn* or *would not open*. `TheatreSet.finish`, `Theatres.open` |
| A theatre is turned or placed wrongly | `TheatreSet.place`, and the `PigeonScreenCenter` node |
| A theatre is too dark or too bright | `TheatreSet.place`'s dimming, and `DARKEST` in `Tuning.kt` |
| A wallet's theatre is not listed | *Settings, Access*: is its network on? The menu names a network it could not search |
| The whole wall is locked | `haven.aol.canisterId`, and *Settings, Access*: is the token's network on? |
