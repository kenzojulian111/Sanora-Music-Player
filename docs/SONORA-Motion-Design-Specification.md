# SONORA — Motion Design Specification
## Motion Language, Interaction Choreography & Animation Direction

**Product:** SONORA (`com.sonora`)  
**Scope:** Motion design only  
**Design target:** Premium local music player with Default, Vinyl, and Poster Now Playing layouts  
**Reference orientation:** Portrait and landscape  
**Document type:** Visual and interaction-motion specification

---

# 1. Purpose

This document defines how SONORA should move.

It is intentionally limited to motion design. It does not define audio architecture, playback-engine behavior, database structure, networking, repository phases, or implementation plans.

The goal is to give every animation in SONORA a consistent visual language so the application feels:

- Tactile, calm, and deliberate.
- Premium without feeling ornamental or overly futuristic.
- Responsive without appearing nervous or excessively elastic.
- Expressive around music and artwork, but restrained around utility actions.
- Consistent across Default, Vinyl, and Poster layouts.
- Coherent in both portrait and landscape orientations.

Motion should explain a state change, preserve spatial context, or add character. An animation that does none of these should normally be removed.

---

# 2. Motion Design Direction

## 2.1 Core character: Cinematic Tactility

SONORA should feel like a carefully designed physical music object translated into a digital interface.

The motion language combines:

1. **Cinematic movement** — artwork, player surfaces, and large layout transitions move with a sense of depth and continuity.
2. **Tactile feedback** — controls respond with compact scale, brightness, and surface changes.
3. **Editorial restraint** — typography and metadata move cleanly, with no unnecessary bouncing.
4. **Mechanical precision** — vinyl, tonearm, seek controls, and audio-related visualizations use deliberate, physically plausible motion.
5. **Ambient continuity** — subtle artwork atmosphere may shift slowly, but must never compete with the music controls.

The overall impression should be closer to a premium audio instrument or physical album collection than a generic animated dashboard.

## 2.2 Motion hierarchy

Not every element deserves the same amount of motion.

| Hierarchy | Elements | Motion character |
|---|---|---|
| Hero | Artwork, vinyl, Now Playing surface | Cinematic, smooth, spatial |
| Primary interaction | Play/pause, seek, navigation, queue | Fast, tactile, direct |
| Secondary interaction | Favorite, repeat, shuffle, menu | Compact, expressive |
| Supporting content | Metadata, lyrics, track details | Quiet, editorial |
| Ambient decoration | Artwork glow, subtle reflections | Slow, low contrast |
| System feedback | Loading, errors, success, disabled | Clear, brief, functional |

The hero layer can be expressive. Utility controls should remain quick and predictable.

## 2.3 What SONORA motion should avoid

Do not use:

- Constant bouncing or overshooting on ordinary controls.
- Large elastic deformation for every tap.
- Excessive parallax that makes the interface feel unstable.
- Random motion unrelated to playback or user input.
- Long entrance animations that delay access to controls.
- Simultaneous movement of every element during a screen transition.
- Rapid flashing, pulsing, or high-contrast animated decoration.
- A vinyl animation that keeps spinning when playback is paused.
- Artwork zooms that crop important album details without purpose.
- Motion that makes text, lyrics, or controls difficult to follow.

---

# 3. Global Motion Tokens

These are the starting values for a consistent motion system. They are design targets, not claims that every animation must use the exact same duration.

## 3.1 Duration scale

| Token | Duration | Intended use |
|---|---:|---|
| `instant` | 80 ms | Press feedback, tiny state acknowledgement |
| `micro` | 120 ms | Icon state, toggle, favorite response |
| `quick` | 160 ms | Button surface, compact controls |
| `standard` | 220 ms | Small panels, tabs, short content changes |
| `emphasized` | 320 ms | Bottom sheets, mini-player expansion |
| `spatial` | 420 ms | Now Playing transition, artwork morph |
| `cinematic` | 560 ms | Large hero transition, layout transformation |
| `ambient` | 8–20 s | Slow decorative artwork atmosphere |
| `continuous` | Playback-driven | Vinyl rotation and progress indicators |

### Timing rules

- Input acknowledgement should begin immediately.
- A tap should not wait for a long entrance animation before responding.
- Most control feedback should finish in 80–220 ms.
- Large surfaces may use 320–560 ms when spatial continuity is clear.
- Ambient loops should be slow enough that users do not consciously track them.
- Reduce or remove decorative ambient movement when the screen is idle or motion reduction is enabled.

## 3.2 Easing library

Use a small, consistent set of easing curves.

| Token | Character | Use |
|---|---|---|
| `standard` | Smooth acceleration and deceleration | General UI movement |
| `decelerate` | Fast start, gentle stop | Entering surfaces and incoming content |
| `accelerate` | Gentle start, fast finish | Exiting surfaces |
| `emphasized` | Stronger acceleration and deceleration | Hero and major layout transitions |
| `linear` | Constant velocity | Vinyl rotation and progress tied to time |
| `softSpring` | Subtle spring settlement | Cards, sheets, and draggable surfaces |
| `mechanical` | Controlled, non-elastic motion | Tonearm and precision controls |

Do not create a separate custom easing curve for every component. Consistency matters more than novelty.

## 3.3 Distance and scale

Use restrained spatial changes.

| Token | Suggested amount | Use |
|---|---:|---|
| `micro-offset` | 2–4 dp | Pressed content feedback |
| `small-offset` | 6–10 dp | Small content entrance |
| `medium-offset` | 12–20 dp | Sheet and panel content |
| `large-offset` | 24–40 dp | Major screen transition |
| `press-scale` | 0.96–0.985 | Button press |
| `card-scale` | 0.98–1.00 | Card selection |
| `hero-scale` | 0.96–1.00 | Artwork transition |

Use opacity and position together for incoming content, but avoid making every element fade and slide at the same time.

## 3.4 Spring character

Use springs selectively.

- **Low stiffness / low bounce:** broad surfaces and bottom sheets.
- **Medium stiffness / minimal bounce:** cards, mini-player, queue rows.
- **High stiffness / no visible bounce:** buttons, toggles, icons, and small controls.
- **Mechanical response:** tonearm, needle, rotary-like controls.

A spring should settle quickly. SONORA should not feel like a collection of rubber toys.

---

# 4. Global Choreography Rules

## 4.1 Entrance choreography

When a screen or major surface appears:

1. Establish the main surface first.
2. Reveal the hero artwork or main content.
3. Bring in metadata.
4. Reveal secondary controls.
5. Reveal supporting details last.

The sequence should be subtle. A stagger is useful only when it clarifies hierarchy.

Recommended stagger intervals:

- Main title and artist: 25–40 ms apart.
- Small groups of controls: 20–35 ms apart.
- Lyrics lines: 35–55 ms apart, only for a deliberate initial reveal.
- Queue rows: 20–30 ms apart, with a short maximum stagger window.

Do not stagger long lists item by item across the entire viewport. That makes the interface feel slow.

## 4.2 Exit choreography

Exiting content should generally move faster than incoming content.

- Fade secondary details first.
- Move or scale the main surface toward its destination.
- Avoid making the entire screen disappear simultaneously if a clear spatial transition is possible.
- Do not delay navigation completion for decorative exit effects.

## 4.3 Continuity

When one element becomes another, preserve its visual identity.

Examples:

- Mini-player artwork should morph into the Now Playing hero artwork.
- The current queue item should remain visually identifiable when the queue sheet opens.
- A selected layout preview should transition into the active Now Playing layout.
- Artwork should not briefly disappear and reload during a layout change if the same artwork is already visible.

## 4.4 Interruption behavior

Animations must remain understandable when interrupted.

- A user can tap Play/Pause while an artwork transition is running.
- A sheet can reverse direction while opening.
- A user can switch tracks before a previous artwork transition finishes.
- A seek gesture takes priority over passive progress animation.
- A new state should retarget the current animation instead of stacking another animation on top.

Never queue several obsolete animations and play them later.

---

# 5. App-Level Motion

## 5.1 Navigation

### Destination changes

Use a restrained spatial transition:

- Incoming page: opacity 0 → 1 with a small 8–12 dp directional offset.
- Outgoing page: opacity 1 → 0 with a smaller offset.
- Duration: 180–240 ms.
- Keep the bottom navigation surface visually stable when possible.

The navigation bar should not jump, resize dramatically, or perform a separate elaborate animation on every destination change.

### Selected navigation item

On selection:

- Icon changes to its active visual state.
- A small background or indicator expands into place.
- Label opacity increases if labels are part of the design.
- The item should not bounce or rotate.

Suggested timing: 160–200 ms.

### Reselection

Tapping the already-selected destination should not replay the full entrance animation. Use a subtle acknowledgement only when the action has a meaningful result.

## 5.2 Mini-player

The mini-player is a persistent bridge between the library and Now Playing.

### Idle state

- Artwork remains still.
- Metadata remains stable.
- Progress updates smoothly but does not visibly jump on every frame.
- Play/Pause feedback is immediate.

### Expand to Now Playing

Use a shared-element-style transition:

1. Mini-player surface expands upward.
2. Artwork scales and travels into the hero position.
3. Title and artist move into their larger typography positions.
4. Background artwork atmosphere becomes visible.
5. Secondary controls enter after the hero settles.

Suggested duration: 360–440 ms.

The transition should feel like opening the current album, not replacing one screen with another.

### Collapse to mini-player

Reverse the spatial relationship:

1. Secondary controls leave.
2. Metadata returns to its compact position.
3. Artwork scales into the mini-player thumbnail.
4. The expanded surface settles into the persistent bar.

Suggested duration: 280–360 ms.

## 5.3 Bottom sheets and modal surfaces

Use a controlled vertical spring.

- Enter from the bottom with a small opacity increase.
- Dim the background gradually.
- Keep the sheet's top edge and drag handle visually stable.
- Use a subtle scale or depth change only if it does not distort text.
- Dismiss with a faster, clean downward movement.

Suggested timing:

- Standard sheet: 280–360 ms.
- Compact menu: 160–220 ms.
- Full-height sheet: 340–440 ms.

Drag interaction should track the finger directly. Do not make the sheet lag behind the user's hand.

## 5.4 Queue

### Opening

The queue should feel connected to the active track.

- The active track remains visually anchored.
- Queue rows enter with a short vertical reveal.
- The current track receives a clear but restrained active treatment.

### Reordering

- The selected row lifts slightly.
- Its shadow/elevation increases.
- Adjacent rows move out of the way continuously.
- The row follows the pointer without excessive spring lag.
- On release, it snaps into its final position with a short settlement.

### Track change

- Previous active indicator fades.
- New active indicator appears.
- Avoid shifting the entire queue unnecessarily.

## 5.5 Search and filters

- Search field focus should produce a small surface emphasis.
- Filter chips should animate their selected background and text color.
- Search result updates should use a short crossfade or restrained content replacement.
- Do not animate every result from zero whenever a character is typed.

---

# 6. Playback Control Motion

## 6.1 Play/Pause

Play/Pause is the most important repeated control in SONORA.

Use a morphing icon transition rather than a large bounce.

**Play → Pause**
- The play triangle contracts and transforms into two pause bars.
- A very small scale response acknowledges the tap.
- The visual state should change immediately.

**Pause → Play**
- The pause bars converge or fade into the play triangle.
- The control returns to its resting scale.

Recommended timing: 140–190 ms.

Do not use a spinning icon for Play/Pause.

## 6.2 Previous and Next

- Brief directional movement or icon nudge.
- No exaggerated shake.
- The next artwork transition can carry the expressive movement instead of making the button itself theatrical.

## 6.3 Favorite

Use a compact state change:

- Unselected star/heart scales up slightly, fills, then settles.
- Selected state can emit a very subtle radial highlight.
- Avoid particle explosions and repeated pulsing.

Recommended timing: 160–220 ms.

## 6.4 Shuffle and Repeat

- Animate icon state and color.
- Repeat-one may transition the small numeral or indicator into place.
- Shuffle should not spin continuously.
- State changes should be understandable without relying on color alone.

Recommended timing: 130–180 ms.

## 6.5 Seek bar

### Passive progress

- Progress moves continuously with playback time.
- The thumb should not jitter.
- The displayed position should remain visually stable.

### User seeking

- Thumb enlarges slightly while dragging.
- Track becomes more visually prominent.
- Timestamp may appear above or beside the thumb.
- On release, the thumb returns to normal size.
- Do not animate the thumb toward an obsolete playback position after the user has taken control.

### Waveform or spectrogram seek surface

If present, selection should be precise and immediate. Decorative waveform movement must not obscure the selected playback position.

## 6.6 Volume

- Thumb responds directly to touch.
- A small value indicator can fade in while dragging.
- Avoid springy volume movement; it is a precision control.

---

# 7. Now Playing — Default Layout

## 7.1 Motion identity

Default is the most balanced layout. It should feel immersive, fluid, and artwork-led without becoming visually busy.

Its motion character is **soft cinematic**.

## 7.2 Artwork entrance

When entering Now Playing:

- Artwork scales from approximately 0.96 to 1.00.
- Opacity rises from 0 to 1.
- A subtle shadow or depth layer settles behind it.
- Metadata follows after the artwork has begun to settle.

Suggested duration: 380–460 ms.

## 7.3 Artwork atmosphere

A blurred or feathered artwork background may shift very slowly.

- Use low-amplitude movement.
- Prefer slow gradient drift over obvious zoom loops.
- Avoid changing the dominant artwork colors too frequently.
- Do not animate the background in a way that resembles a flashing light.

Ambient movement should be nearly imperceptible.

## 7.4 Metadata transition

When the track changes:

- Title and artist crossfade with a small vertical offset.
- Keep the overall metadata block anchored.
- Long titles should not cause the whole layout to jump.
- Use a short outgoing fade followed by an incoming reveal.

Suggested duration: 180–260 ms.

## 7.5 Layout change away from Default

When switching to Vinyl or Poster:

- Preserve the current album artwork as the transition anchor.
- Move the artwork into the new layout's hero position.
- Reposition metadata and controls rather than fading the entire screen to black.
- Apply the new layout after the transition begins, not after a disruptive blank frame.

---

# 8. Now Playing — Vinyl Layout

## 8.1 Motion identity

Vinyl is SONORA's signature physical-object experience.

It should evoke a premium turntable, not a cartoon record player.

The core motion should feel:

- Rotational and continuous.
- Mechanically controlled.
- Smooth and stable.
- Tactile when touched.
- Quiet when paused.

## 8.2 Record construction and motion

The record includes:

- Main disc.
- Concentric grooves.
- Center label using album artwork.
- Spindle.
- Subtle reflected light.
- Optional low-contrast dust or surface detail.

### Rotation

- Rotate at a constant linear angular velocity while playing.
- Use linear motion, not an ease-in/ease-out loop.
- Avoid random speed variation.
- Avoid wobble unless it is a deliberate visual design choice and extremely subtle.
- Rotation must remain visually stable when the UI recomposes or changes orientation.

The record should stop rotating when paused. It should not slowly drift unless a separate deliberate stop animation is designed.

### Start playback

1. The record begins rotating with a short, smooth acceleration.
2. The tonearm moves toward the record.
3. The needle settles into the playing position.
4. Normal rotation continues.

The record should not wait for the tonearm animation to finish before playback-state feedback appears.

### Pause playback

1. Tonearm lifts from the groove.
2. Record rotation decelerates smoothly.
3. Record comes to rest.
4. UI remains still.

The stop should feel mechanical, not abrupt.

### Resume playback

1. Record starts rotating.
2. Tonearm lowers into the groove.
3. Rotation reaches its stable speed.

Do not replay the full intro sequence every time the user briefly toggles pause.

## 8.3 Tonearm

The tonearm should behave as a rigid mechanical object.

- Rotate around a fixed pivot.
- Use a controlled angular path.
- Keep the needle aligned with the record surface.
- Avoid rubber-like bending.
- Use a short, precise lift before moving away from the record.

The tonearm should not swing dramatically across the disc.

### Suggested choreography

| Event | Movement |
|---|---|
| First Play | Lifted/rest position → controlled swing → needle drop |
| Pause | Needle lift → return to rest or hover |
| Resume | Move to groove position → needle drop |
| Track change | Brief lift → reposition → needle drop |
| Stop | Lift → return to rest |

A track change should not cause the tonearm to teleport.

## 8.4 Needle-drop interaction

When the user drags the tonearm or needle:

- Show a clear active interaction state.
- Keep the tonearm connected to its pivot.
- Preview the target position.
- Use subtle haptic ticks at meaningful seek intervals, not on every pixel of movement.
- Release should settle precisely at the chosen position.

Do not allow decorative tonearm motion to interfere with the seek gesture.

## 8.5 Touch-drag vinyl interaction

If direct record scrubbing is supported:

- The disc follows the user's angular movement.
- Gesture velocity may influence the visual movement, but must not create unpredictable playback seeking.
- A clear visual cue should indicate that the user is scrubbing rather than merely rotating decoration.
- On release, the visual state settles to the actual playback position.

Avoid making the record freely spin like a toy.

## 8.6 Vinyl and playback progress

The record rotation is a playback-state visual, not a progress indicator. Do not infer elapsed time from rotation angle unless the design deliberately establishes a calibrated relationship.

## 8.7 Vinyl idle behavior

- Paused: still.
- Playing: constant rotation.
- Screen off: no visible animation requirement.
- Backgrounded: no decorative animation requirement.
- Returning to foreground: resume from the current playback state without replaying an entrance sequence.

---

# 9. Now Playing — Poster Layout

## 9.1 Motion identity

Poster is editorial, graphic, and typography-led.

Its motion should resemble a refined music magazine cover or animated album poster.

It should be more typographic than Default and less mechanical than Vinyl.

## 9.2 Entrance

Suggested sequence:

1. Poster artwork or dominant visual field fades and scales into place.
2. Main title reveals through a short mask or vertical clipping motion.
3. Artist metadata appears.
4. Playback controls fade upward into their resting position.
5. Secondary metadata appears last.

Keep the title readable during the reveal. Never animate letter-by-letter for long text.

## 9.3 Typography motion

Use:

- Short line reveals.
- Small vertical translations.
- Opacity transitions.
- Masked reveal for selected hero text.

Avoid:

- Per-character bouncing.
- Large elastic typography.
- Fast tracking changes that make words difficult to read.
- Continuous animated text.

## 9.4 Artwork movement

Artwork may use a very slow crop or parallax drift, but the movement should remain subordinate to typography.

When the track changes, transition the artwork with a crossfade or short directional replacement. Do not spin or flip the poster.

## 9.5 Controls

Controls should enter cleanly and stay visually quiet.

The Poster layout should not turn ordinary button feedback into a competing visual event.

---

# 10. Portrait and Landscape Transitions

## 10.1 General rule

Orientation changes should reflow the layout, not restart the Now Playing experience.

Preserve:

- Current artwork.
- Current track metadata.
- Playback controls.
- Selected layout theme.
- Active lyrics position.
- Open/closed state where preservation makes sense.

## 10.2 Portrait → Landscape

- Artwork moves toward the left hero region.
- Metadata and controls move toward the right content region.
- Secondary actions settle into the available space.
- Avoid rotating the entire portrait screen as a single flat image.

Suggested duration: 320–440 ms.

## 10.3 Landscape → Portrait

- Hero artwork returns to the central portrait position.
- Metadata and controls reorganize into a vertical hierarchy.
- Keep the active track context visible throughout the transition.

Suggested duration: 300–420 ms.

## 10.4 Motion continuity

Use shared positions and bounds wherever possible. The same artwork should travel to its new location rather than disappear and reappear.

Do not add a large 3D flip between orientations. It is visually expensive and does not help users understand the new layout.

---

# 11. Lyrics Motion

Lyrics should prioritize reading and synchronization.

## 11.1 Active line

- Active line gains opacity and visual emphasis.
- Previous line reduces emphasis without vanishing immediately.
- Upcoming line remains readable.
- The active line should move into a stable reading position.

Use a short transition around 180–260 ms.

## 11.2 Line progression

- Prefer smooth vertical tracking.
- Avoid jumping the entire lyrics view on each line.
- Keep the active line near a predictable anchor.
- Do not animate word-by-word unless reliable word timing exists.

## 11.3 Original / Furigana / Romaji switching

Changing text mode should preserve the current lyric line and reading position.

Use a short crossfade or content morph. Avoid a full-screen reload animation.

## 11.4 Manual lyric selection

When the user taps a lyric line:

- Highlight the selected line immediately.
- Use a subtle background or opacity treatment.
- If selection causes seeking, provide a compact confirmation response.
- Do not animate every surrounding line excessively.

## 11.5 Long lyrics

For long lists:

- Do not stagger every line on initial load.
- Keep scrolling fluid.
- Preserve the user's manual scroll position when appropriate.
- Avoid automatic scrolling that fights a user's touch gesture.

---

# 12. Audio Pipeline and Visualizer Motion

This section describes only visual motion, not audio processing behavior.

## 12.1 Audio Pipeline sheet

- Timeline nodes reveal from top to bottom.
- Connection lines draw in after the nodes are visible.
- Status indicators appear with short opacity/scale transitions.
- Expanded detail rows open with a restrained height and opacity transition.

The animation must not make an unverified status look more authoritative than it is.

## 12.2 Signal path visualization

- Signal flow may use a subtle traveling highlight.
- Keep the speed slow enough to follow.
- When the pipeline is static, the visualization should remain static.
- Do not create a permanently glowing, rapidly traveling signal.

## 12.3 Frequency response graph

- Curves should interpolate smoothly when the selected profile changes.
- Axes and labels should remain stable.
- Avoid redrawing the entire graph with a dramatic animation.
- Use a short transition for curve changes, approximately 180–280 ms.
- Keep Left and Right curves distinguishable without relying only on animation.

## 12.4 Spectrum visualizer

If a spectrum visualizer is displayed:

- Use attack and decay smoothing.
- Avoid sudden full-height jumps caused by raw frame changes.
- Keep the visualizer subordinate to the artwork and controls.
- Provide a static or reduced-motion alternative.
- Do not make it pulse aggressively when the audio is quiet.

---

# 13. Library and Content Motion

## 13.1 Album cards

- On press: scale down slightly, then return.
- On selection: use a subtle elevation or surface emphasis.
- Artwork should not zoom independently from its card unless that movement helps establish a transition.

## 13.2 Album detail

When entering an album:

- Shared artwork grows into the hero position.
- Album metadata enters after the artwork begins to settle.
- Track list appears with minimal stagger.
- The list should remain immediately usable.

## 13.3 Track rows

- Press feedback uses a small surface tint and scale response.
- Selected or currently playing rows receive a persistent state treatment.
- Track changes update the active row without flashing the entire list.

## 13.4 Grid/list changes

When switching between grid and list:

- Preserve the identity and ordering of content.
- Use a restrained bounds/position transition when feasible.
- Avoid making every item fly across the screen.
- Keep the transition short enough that scrolling can resume quickly.

## 13.5 Artwork loading

- Use a stable placeholder.
- Fade artwork in when available.
- Avoid shimmer that runs indefinitely.
- Do not flash between placeholder and image during rapid recomposition.

---

# 14. Microinteractions and Surface Details

## 14.1 Buttons

Button feedback should be immediate and small.

Recommended sequence:

- Press: scale to 0.97–0.985.
- Surface: slight tint or brightness adjustment.
- Release: return to 1.0 with a short settle.

Do not add rotation unless the icon itself represents rotation.

## 14.2 Glass surfaces

For liquid-glass surfaces:

- Specular highlights may shift subtly with surface movement.
- Blur changes should be restrained.
- Glass should not wobble independently from its container.
- Refraction should not distort text or icons.
- Surface transitions should follow the sheet or card, not run as separate decorative animations.

## 14.3 Toggles

- Thumb moves directly and settles quickly.
- Track color transitions with the thumb.
- No bounce larger than the thumb itself.
- Disabled state changes should be clear but subdued.

## 14.4 Menus

- Small scale and opacity entrance.
- Anchor the menu visually to its triggering control.
- Dismiss quickly.
- Avoid a large zoom from the center of the screen.

## 14.5 Toasts and snackbars

- Enter with a short vertical movement and fade.
- Exit faster than entrance.
- Avoid bouncing.
- Do not obscure the primary playback controls for long.

## 14.6 Haptic relationship

Haptics should reinforce meaningful motion events:

- Button press confirmation.
- Favorite state change.
- Seek interval or snap point.
- Tonearm drop or meaningful mechanical interaction.
- Queue reorder release.

Do not trigger haptics continuously during ambient animation or every frame of a drag.

---

# 15. Motion Accessibility and User Control

Motion design must remain usable for people who prefer less movement.

Provide a reduced-motion behavior that:

- Removes ambient artwork drift.
- Removes unnecessary parallax.
- Replaces large spatial transitions with short fades.
- Stops decorative looping effects.
- Preserves necessary state feedback.
- Keeps direct manipulation responsive.

Do not remove all feedback. A user still needs to know whether a control changed state.

Avoid rapid flashing and repeated high-contrast pulses. Ensure motion does not cause text to become unreadable or controls to move away from a user's expected touch location.

---

# 16. Motion Performance Rules

These rules are included because performance directly affects the perceived quality of motion.

- Audio controls should respond independently of decorative animation.
- Avoid animating large blurred surfaces continuously.
- Avoid simultaneous expensive blur, shadow, clipping, and scaling effects on multiple full-screen layers.
- Prefer animating transforms and opacity over repeatedly changing complex layout geometry.
- Keep artwork atmosphere low-frequency and low-amplitude.
- Stop decorative loops when they are not visible.
- Do not restart continuous motion because of a harmless UI recomposition.
- Do not allow background animations to compete with active playback or navigation.
- High-refresh displays may look smoother, but the design must remain coherent at 60 Hz.
- If rendering performance drops, remove decorative layers before reducing the responsiveness of controls.

---

# 17. Motion State Matrix

Use this matrix as the reference for the visual state of each major element.

| Element | Playing | Paused | Buffering/loading | Screen inactive |
|---|---|---|---|---|
| Vinyl disc | Continuous rotation | Static | No fake rotation | Static |
| Tonearm | In groove | Lifted/resting | Stable, no repeated movement | Static |
| Artwork atmosphere | Very subtle | Static or nearly static | Static | Static |
| Progress bar | Smooth progression | Static | Indeterminate only if needed | No decorative animation |
| Play/Pause | Pause icon | Play icon | Clear loading/disabled state | Static |
| Lyrics | Active line follows playback | Holds position | Retains readable state | Static |
| Spectrum | Playback-reactive | Hidden or static | Hidden or neutral | Static |
| Queue | Static content | Static content | Static content | Static |

---

# 18. Recommended Motion Review Checklist

Use this checklist when reviewing any SONORA animation.

### Purpose
- [ ] Does the motion communicate a state change, spatial relationship, or meaningful feedback?
- [ ] Does it have a clear start and end state?
- [ ] Would removing it make the interaction less understandable?

### Timing
- [ ] Does input feedback begin immediately?
- [ ] Is the duration appropriate for the hierarchy of the element?
- [ ] Does the motion avoid delaying access to controls?

### Consistency
- [ ] Does it use the shared duration and easing vocabulary?
- [ ] Does it behave consistently across Default, Vinyl, and Poster?
- [ ] Does it remain coherent in portrait and landscape?

### Interruption
- [ ] Can the animation be interrupted or retargeted safely?
- [ ] Does a new track or playback state supersede obsolete motion?
- [ ] Does direct user input take priority over passive animation?

### Readability
- [ ] Does text remain readable?
- [ ] Does the active control remain easy to locate?
- [ ] Is the motion free from unnecessary flashing or excessive bounce?

### Performance
- [ ] Are hidden decorative animations stopped?
- [ ] Does the UI remain responsive under reduced frame rate?
- [ ] Does reduced-motion behavior remain understandable?

---

# 19. Priority Motion Work

The following order is a design priority, not an implementation roadmap.

## Priority A — Essential motion identity
1. Play/Pause icon transition.
2. Mini-player ↔ Now Playing shared transition.
3. Bottom sheet movement.
4. Artwork and metadata track-change transition.
5. Seek interaction feedback.
6. Basic navigation selection.

## Priority B — Signature SONORA motion
1. Vinyl continuous rotation.
2. Tonearm lift, swing, and needle drop.
3. Default artwork atmosphere.
4. Poster typography reveal.
5. Portrait ↔ landscape spatial reflow.
6. Queue reorder movement.

## Priority C — Supporting polish
1. Lyrics progression and mode switching.
2. Album detail shared artwork transition.
3. Frequency response curve transition.
4. Audio Pipeline timeline reveal.
5. Favorite, shuffle, and repeat microinteractions.
6. Glass surface highlights and subtle depth transitions.

Do not start with Priority C while essential interactions still feel inconsistent.

---

# 20. Final Motion Principles

SONORA's motion system should follow these principles:

1. **Music leads.** Motion supports the listening experience and never competes with it.
2. **The artwork is the hero.** Large visual transitions should preserve artwork continuity.
3. **Controls are precise.** Small interactions should be fast, clear, and restrained.
4. **Vinyl behaves mechanically.** Rotation is continuous; the tonearm moves with controlled physical intent.
5. **Poster behaves editorially.** Typography reveals with confidence and restraint.
6. **Default behaves cinematically.** Artwork, metadata, and controls transition as one coherent composition.
7. **Orientation changes preserve context.** The interface reflows instead of restarting.
8. **Motion is interruptible.** New user input always takes priority over obsolete animation.
9. **Reduced motion remains first-class.** The experience stays understandable without decorative movement.
10. **No motion without purpose.** Every animation must earn its place.

**The desired result:** SONORA should feel alive when the user interacts with it, calm while the user listens, and visually distinctive without turning every movement into a performance.
