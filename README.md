# ProBrush Studio — Procreate-style painting engine (Kotlin + OpenGL ES 3.0)

A from-scratch digital painting core for Android: no third-party libraries, no
AndroidX, no image-processing dependency. Only the Android framework
(`android.opengl.GLES30`, `GLSurfaceView`, `MotionEvent`) and the Kotlin stdlib.

Package: `com.probrush.studio` · minSdk 24 · targetSdk 34 · Kotlin 1.9 · AGP 8.5

## Get the APK from GitHub Actions

Every push runs `.github/workflows/build.yml`: JDK 17, Android SDK (platform 34),
Gradle 8.7, `gradle assembleDebug --no-daemon`, then uploads
`app/build/outputs/apk/debug/*.apk` as the workflow artifact
**`ProBrushStudio-Debug-APK`** (Actions tab ▸ the latest "Build Debug APK" run ▸
Artifacts). `workflow_dispatch` also lets you start it by hand.

## Open in Android Studio

1. `File ▸ Open` the `ProBrushStudio` folder (the root, not `app/`).
2. Let Gradle sync. The Gradle wrapper (8.7) is included — `./gradlew assembleDebug`
   also works from a terminal with JDK 17.
3. Run on a device or emulator that supports OpenGL ES 3.0 (every device from
   roughly 2013 onward; an emulator needs "GPU: Host" or "SwiftShader").

## Files

| File | Role |
|---|---|
| `MainActivity.kt` | HUD wiring, immersive dark UI, colour dialogs, live size preview, layers drawer wiring |
| `activity_main.xml` | Top bar (Undo / Redo / Clear / Eraser / Color), Layers button, sidebar sliders, layers drawer |
| `CanvasGLSurfaceView.kt` | GL surface, `Camera2D`, touch + gesture handling, inverse-matrix unprojection, layer commands |
| `CanvasRenderer.kt` | GLES 3.0 setup, per-layer FBOs, ping-pong blend compositor, instanced dab rendering, screen pass |
| `LayerManager.kt` | `PaintLayer`, `BlendMode`, the layer stack, background layer, add / delete / duplicate / reorder |
| `LayerAdapter.kt` | Layers drawer list adapter (thumbnail, name, visibility checkbox) |
| `StrokeInterpolator.kt` | `BrushSettings`, streamline EMA stabilizer, Catmull-Rom spline, spacing walker, taper |
| `BrushPreset.kt` | The six built-in brushes (`BrushPresets.ALL`) and `BrushTextureKind` |
| `BrushTextureGenerator.kt` | Procedural 256x256 brush stamp textures generated on the GL thread |
| `BrushAdapter.kt`, `BrushStrokePreview.kt` | Brush Library list rows with a live rendered curved-stroke thumbnail |
| `EyedropperOverlayView.kt` | Dual-ring eyedropper loupe (84dp, ring split sampled / previous colour, magnified centre) |
| `ExportManager.kt` | PNG export through MediaStore (scoped storage) + share sheet |
| `QuickShapeDetector.kt` | Recognises a held stroke as line / circle / ellipse / rectangle / triangle |
| `SymmetryManager.kt` | Symmetry mode, mirror transforms and the guide-line geometry |
| `SelectionManager.kt` | Selection polygon, bounds, transform state and hit testing |
| `SelectionOverlayView.kt` | Marching ants, transform bounding box, 8 handles + rotation handle |
| `AdjustmentManager.kt` | Live HSB / colour-balance parameter state for the adjustment preview |
| `PhotoImportManager.kt` | Gallery photo decode with `inSampleSize` downscaling to 2048 px |
| `ReferenceWindowView.kt` | Floating reference card: canvas overview / reference photo + eyedropper |
| `DrawingGuideOverlay.kt` | Zoom-aware 2D grid, isometric and 1-point perspective guides |
| `TimeLapseRecorder.kt` | 720x720 JPEG keyframes, H.264 MP4 export (MediaCodec/MediaMuxer) + share |
| `LiquifyManager.kt` | Liquify warp mode / size / strength state |
| `GalleryActivity.kt` | Launcher gallery: 2-column project grid, canvas presets, card actions |
| `ProjectStorageManager.kt` | `project.json` + `layer_<id>.png` + `thumbnail.png` per project |
| `ColorDropManager.kt` | Scanline flood fill with a soft-edged threshold (ColorDrop) |
| `TextToolManager.kt` | Typography state + text rasteriser (5 fonts, tracking, alignment) |
| `AnimationManager.kt` | Animation Assist state (FPS, onion skin, hold durations, playback mode) |
| `AnimationExporter.kt` | Streaming 1080p H.264 animation encoder (MediaCodec + MediaMuxer) |
| `ProcreateSpringAnimator.kt` | AndroidX SpringAnimation helpers: popover morphs, slides, button bounce |
| `AnimationTimelineView.kt` | Custom frame strip: spring selection ring, hold badge, finger scrubbing |
| `CurvesView.kt` | Interactive 256-step RGB tone curve editor (RGB / R / G / B channels) |
| `MeshWarpRenderer.kt` | 4x4 (16-point) triangle-mesh warp for Distort / Warp transforms |
| `ObjModelLoader.kt` | Wavefront .obj parser + procedural sample sphere |
| `PbrLayerManager.kt` | 3-channel PBR FBOs (albedo / roughness / metallic) + material presets |
| `Model3DViewer.kt` | Cook-Torrance GGX viewer, raycast UV painting, orbit camera |
| `GifEncoder.kt` | Pure Kotlin GIF89a encoder (LZW, NETSCAPE loop, 256-colour cube) |
| `KeyframeAnimator.kt` | Translation / Scale / Rotation / Opacity keyframe tweening |
| `CustomBrushCreator.kt` | PNG stamp brush creator, saves under Imported / Custom |
| `PsdExporter.kt` | Pure Kotlin layered .PSD writer (RLE, blend keys, composite) |
| `QuickMenuView.kt` | Radial 6-slice QuickMenu (tap / flick / long-press reassign) |
| `PressureCurveView.kt` | 180x120dp pressure / velocity response curve (3 handles, 256 LUT) |
| `BrushAssetLoader.kt` | Loads bundled 512x512 brush shape + grain PNGs from assets/brushes |
| `GalleryAdapter.kt` | Elevated artwork cards: white-composited thumbs, press scale, ••• menu |
| `AnimationAudioManager.kt` | Audio track import, MediaPlayer preview, MP4 mux source |
| `CropResizeOverlay.kt` | Draggable crop rectangle with corner / edge handles + size pill |
| `StrokeStabilizer.kt` | 3-stage live stabiliser: one-euro filter, pull-string, window smoothing |
| `MangaStudio.kt` | Manga bitmap generators: page frame, panel split, speed lines, bubbles |
| `CameraTrackManager.kt` | Camera keyframes (zoom/pan/rotation) + 4-frame impact shake |
| `CameraFrameOverlay.kt` | 16:9 CAM viewfinder border with badge |
| `SoundFxManager.kt` | Procedural PCM sound effects + brush ASMR (AudioTrack) |
| `MangaToolOverlay.kt` | Interactive placement: knife line, focal crosshair, bubble circle |
| `UndoManager.kt` | Layer-aware GPU snapshot undo/redo (pixels, layer add, layer delete) |
| `BrushPreviewView.kt` | Overlay: live brush-size ring + "% · px" pill, opacity percentage pill |
| `ProSlider.kt` | Vertical Procreate slider (tapered thumb) for size and opacity |
| `ColorDiscView.kt` | 28dp circular active-colour disc with the 1.5dp white ring |
| `ColorPickerView.kt` | Hue ring + saturation/brightness disc for the colour popover |
| `LoupeView.kt` | Eyedropper loupe (top half = new colour, bottom half = previous) |

## Brush Studio

Six presets, each with its own procedural 256x256 stamp generated by a GLSL shader
(`BrushTextureGenerator`, channels: R = stamp mask, G = grain):

| Brush | Stamp | Character |
|---|---|---|
| HB Sketch Pencil | grainy graphite | scatter, velocity/pressure opacity, crisp taper |
| Technical Ink Pen | hard circle | streamline 0.85, strong pressure taper, sharp ends |
| Chisel / Copic Marker | angled ellipse (35°) | semi-transparent build-up, slight edge bleed |
| Soft Airbrush | gaussian falloff | flow 0.15, soft shading |
| Watercolor Wash | blotchy edge | random rotation, size jitter, wet-edge darkening in the shader |
| Textured Charcoal / Pastel | rough grain | heavy spacing, heavy scatter |

**Streamline** (`StrokeInterpolator`): every sample goes through an EMA string-pull
(`alpha = 1 - 0.92 * streamline`, 0 = raw input, 1 = ultra-smooth calligraphy); when
the finger lifts the filter runs forward six steps so the line reaches the last real
sample. **Taper**: the first dabs ramp from 0.15x to full size and, on lift, a short
flick of shrinking dabs closes the stroke.

**Brush Library popover** (brush icon in the toolbar, left of Eraser): scrollable list
of the six presets with a live curved-stroke preview, name and category, plus
Streamline / Spacing / Taper sliders and a **Reset Brush** button for the active brush.
The eraser keeps the selected brush's stamp and feel — only the blend changes.

## Tools

**Brush / Smudge / Eraser** (`ToolMode`) — the three tool buttons on the right of the
toolbar pick the mode; the active one gets a `#2C2C2E` pill and the accent tint.

**GPU Smudge** — shares the active brush's stamp texture, size, spacing and
streamline; it never paints the brush colour. Two 128x128 ping-pong carry targets
hold the paint being dragged. On touch down the carry is cleared (blank canvas stays
blank). For every dab: (1) the carried patch is stamped onto the layer masked by the
soft brush tip and scaled by the pull strength (opacity slider), (2) the layer patch
under the dab is mixed into the carry — `mix(oldCarry, newSample, 0.65)` — so the
paint fades out like a blending stump. A dab whose carry alpha is below 0.004 is
discarded, so an empty carry can never deposit black. The active tool is mirrored to
the renderer on the GL thread (`CanvasRenderer.setTool` / `currentTool`). Strokes go
through the normal undo snapshot.

**Eyedropper loupe** — started by the middle square button in the left capsule or by
long-pressing the canvas for 350 ms without moving. The 84dp loupe floats 60dp above
the finger: the 12dp ring shows the live sampled colour on top and the previous
colour below (1.5dp hairline between), the centre shows a magnified 16x16 canvas
patch with a crosshair (`glReadPixels` on the composite FBO). Releasing scales it
down in 150 ms, applies the colour, updates the disc and ticks the haptic.

**Canvas actions (wrench, far left)** — Export PNG (with background), Export
Transparent PNG (the Background layer is hidden for the readback so the PNG carries
true alpha) and Reset Canvas View. Exports are 2048x2048 lossless PNGs saved to
`Pictures/ProBrushStudio/` through `MediaStore.Images.Media` on Android 10+ (no
storage permission), with an optional share sheet; older versions fall back to the
public Pictures folder and then to the app's own Pictures directory.

## QuickShape

Hold the finger still for **400 ms** at the end of a brush or eraser stroke: the stroke
is recognised by `QuickShapeDetector` (straightness for a **line**, corner detection on
a resampled closed loop for **rectangle / triangle**, aspect ratio for **circle /
ellipse**), a haptic ticks and a pill shows *Line Created / Circle Created / Ellipse
Created / Rectangle Created / Triangle Created*.

The raw stroke is wiped by restoring the pre-stroke undo snapshot
(`UndoManager.restoreTopPixels`, the entry stays on the stack so undo still works) and
the snapped outline is redrawn through the same brush engine (texture, size, taper,
colour, pressure). A snapped **line** stays live while the finger is down: dragging
moves its endpoint, and a second finger snaps the angle to 15 degree steps.

## Symmetry

The Canvas Actions popover holds the symmetry selector: **Off, Vertical Mirror,
Horizontal Mirror, Quadrant (4-way), Radial / Kaleidoscope (8-way around the canvas
centre)**. When a mode is active the renderer expands every dab into 2 / 4 / 8
instances (mirrored or rotated about the canvas centre) before the single instanced
draw call, so all copies render together. The guide lines are a screen-space overlay
(`#8038BDF8`, drawn with a tiny line shader over the viewport) — they never touch the
layer FBOs or the exported PNG.

## Animation Assist

Canvas Actions ▸ **Animation Assist** turns the paint layers into animation frames and
shows a floating timeline (`#F21C1C1E`, 18dp, `#323236` border): Play/Pause, Settings,
a scrollable strip of 44dp frame thumbnails (blue `#0A84FF` border on the active frame),
long-press for **Duplicate Frame / Hold Duration (1–10) / Delete Frame**, and **+ Frame**
to add a blank frame after the current one.

Tapping the active frame (or long-pressing any frame) opens the **Frame Options**
popover: **Hold Duration (1–24)** slider, **Static Background** / **Static Foreground**
pins, **Duplicate Frame**, **Clear Frame** and **Delete Frame**. Frames with a hold
greater than 1 show a `×N` badge, and dragging a finger across the strip scrubs the
frames live.

While paused the compositor draws **onion skins**: up to 4 previous frames tinted
`#FF453A` and 4 next frames tinted `#30D158` at 35% / 22% / 13% / 8% alpha (scaled by
the Onion Skin Opacity setting), with the active frame and the pinned static
background / foreground at full colour. Settings holds **FPS (1–60, default 12)**,
**Onion Skin Frames (0–4)**, **Onion Skin Opacity**, **Blend Primary Frame**,
**Playback Mode** (Loop / Ping-Pong / One Shot) and **Export Animation (MP4)** — each
frame is composited (pinned background + frame + pinned foreground) over the background
at 1080×1080, streamed into MediaCodec and muxed to `Movies/ProBrushStudio`, with a
Share dialog at the end.

## Step 11: ColorDrop, text tool, first-launch canvas

- **ColorDrop** — drag from the active colour disc in the top-right: a 28dp droplet
  pill follows the finger. Releasing over the canvas floods the region under it with a
  scanline flood fill (threshold 0–100%, default 35%, alpha-lock aware, soft edge blend
  so anti-aliased lineart fills without a halo). The top capsule
  "ColorDrop Threshold: 35%" re-fills live as you drag the slider; ✓ commits and ✕
  restores the snapshot.
- **Add Text** (Canvas Actions) — creates a new layer and shows a dark text-entry bar
  with live preview plus a typography bar: font style (Sans-Serif, Serif, Monospace,
  Cursive, Condensed Bold), size, letter spacing, alignment (Left / Center / Right) and
  colour synced with the colour disc. The text block moves with one finger and
  pinch-scales / rotates with two; ✓ rasterises it onto the layer, ✕ removes it.
- **First launch** — when the gallery is empty, "Artwork 1" (2048×2048, white) is
  created automatically so the app never opens to a blank gallery.

## Crop & Resize, Drawing Assist, Wet Mix

- **Crop & Resize** (Canvas Actions): a draggable crop rectangle with 8 handles, rule of
  thirds guides and a live `W × H px` pill (clamped 256..4096). Apply runs a GPU FBO
  pass on the GL thread: every layer is read back, all canvas-sized render targets are
  deleted, `canvasW` / `canvasH` (now `var`) are updated, each layer gets new
  `(newW × newH)` FBOs, the saved pixels are re-drawn at the crop offset, the ortho
  projection and camera are reset and the undo history is cleared — no Activity or GL
  context restart.
- **Drawing Assist**: toggle in the Drawing Guide bar (and in Layer Options). With an
  active guide, stroke points are projected onto the nearest allowed direction from the
  stroke origin — horizontal / vertical for the 2D grid, 30° / 150° / 90° for the
  isometric grid, the ray through the vanishing point (or H/V) for 1-point perspective.
- **Wet Mix & Dual Brush** (Brush Library, Tune tab): **Dilution** blends the composite
  colour under the tip into the brush colour (`mix(uColor, canvasColour, dilution)`,
  sampled through the new `vCanvasPos` varying), **Charge** depletes the dab alpha along
  the stroke, and the **Dual Brush** button cycles a secondary mask texture (None, Paper
  Grain, Canvas Weave, Splatter, Halftone) that multiplies the final alpha in the
  fragment shader.

## Selection suite & animation audio

- **Magic Wand** (`SelectionManager.wandMask`): scanline flood fill of the contiguous
  colour region under a tap on the active layer, with a live threshold; the resulting
  8-bit mask is uploaded straight into the selection mask texture so the existing lift,
  transform and apply pipeline works unchanged.
- **Feather** blurs that mask (separable box blur, up to 24 px) before lifting,
  **Invert** restores the layer and lifts everything outside the previous mask, and
  **Colour Fill** mode fills any closed lasso / rectangle selection with the active
  colour and bakes it immediately.
- **Animation audio**: 🎵 Add Audio in the Animation Settings popover imports an
  mp3 / wav / m4a file, previews it through `MediaPlayer` in sync with frame playback
  and `AnimationExporter` muxes the audio track (MediaExtractor -> MediaMuxer) into the
  exported MP4.

## Radial QuickMenu

### QuickMenu touch model

`ACTION_DOWN` on a slice arms a manual `Handler` long-press (700 ms). `ACTION_MOVE`
cancels it as soon as the finger travels more than 8dp, so sweeping around the wheel
only highlights slices (blue tint, 1.08x scale, CLOCK_TICK haptic on each new slice);
`ACTION_UP` runs the hovered slice and closes the menu. The shortcut picker only opens
when the finger stays completely still on a slice for 700 ms.


The wheel always opens at the exact centre of the screen (`QuickMenuView.showCentered()`
uses the view's own width/height, which fills the root), ignoring the tap coordinates,
so all six slices stay fully visible and never clip off the left edge or overlap the
side slider. Long-pressing a slice opens a glassmorphic **QuickMenu Shortcut** card
(22dp corners, `#F21C1C1E`, 1dp `#38383C`) with 12dp dark pill rows and a Cancel pill —
the old `AlertDialog.Builder` is gone.

## One-tap landscape / portrait toggle

A 20dp `ic_screen_rotate` button sits in the top toolbar (the flat weighted row keeps
all 13 items inside 360dp) and the Canvas Actions (wrench) popover has a
"Rotate Screen (Landscape / Portrait)" row. Tapping either toggles
`requestedOrientation` between `SCREEN_ORIENTATION_SENSOR_LANDSCAPE` and
`SCREEN_ORIENTATION_PORTRAIT` with a CLOCK_TICK haptic.

`MainActivity` already declares `configChanges="orientation|screenSize|screenLayout|keyboardHidden"`,
so the activity and the GL layer FBOs survive the rotation;
`onConfigurationChanged` re-fits the camera (`refitAfterRotation` -> `animateCameraToFit`)
and re-applies the immersive bars, so no stroke is ever lost.

## Brush Library crash fix & flat toolbar

Tapping the Brush icon crashed because the category tab icon array had 7 entries while
the category list grew to 8 with **Manga & Screentones** — `categoryIcons[i]` threw
IndexOutOfBounds when the tabs were built. The array now has an `ic_cat_manga` icon and
indexes with `i % size`. The popover open is wrapped in a try/catch (a toast is shown
instead of crashing), and `ProcreateSpringAnimator.popIn` posts itself when the view is
not measured yet, so it never uses a NaN pivot.

The top toolbar is a flat weighted row: 11 icons with `layout_weight=1` (36dp tall,
4dp padding, 1dp side margins) and a 24dp Color Disc pinned at the right, inside 6dp
padding — all 12 items always fit a 360dp screen with no horizontal clipping.

## Gallery Delete All & HUD fixes

- The artwork context menu gains a **Delete All** row (same 48dp row, 20dp red sweep
  icon) below Delete. It opens the same glass confirmation card with the title
  "Delete All Artworks?" and the "This will permanently delete all saved projects from
  your Gallery." message, Cancel (`#2C2C2E`) and a red **Delete All** pill; confirming
  wipes every folder under `filesDir/projects` and refreshes the grid.
- The Animation Settings popover is now a ScrollView capped at 60% of the screen height
  and anchored above the timeline (popup height measured, offset up by that height), with
  every row on a consistent `#2C2C2E` 12dp pill (`AnimRowPill`).
- The top toolbar keeps the left tool group inside a HorizontalScrollView while the right
  group (Stabilizer, Brush, Smudge, Eraser, Layers, Color Disc) is pinned, and icons use
  30dp boxes with 4dp spacing, so nothing clips off the right edge on narrow screens.

## Tactile sound effects & brush ASMR

`SoundFxManager` synthesises every cue as a tiny 16-bit mono 44.1 kHz PCM buffer at
startup and plays it on a background `HandlerThread` with a low-latency `AudioTrack`:
QuickShape snap (420→680 Hz glass pop), ColorDrop (300→540 Hz droplet), undo / redo
clicks (260 / 320 Hz), a 500 Hz layer tick, and a looping pink-noise paper scratch whose
volume follows the stroke velocity and fades out when the finger stops. Both toggles sit
in **Actions ▸ Prefs** and persist in SharedPreferences — **Sound Effects** (default on)
and **Brush ASMR (Paper Scratch)** (default off). Playback checks the stream mute /
ringer state inside try/catch.

## Layers drawer

Rows follow the Procreate look: the active layer gets a `#0A84FF` pill, the thumbnail is
44x34dp, a blend-mode short code (N, M, S, O, A, Cd, Dk, Cb, Lb, Lt, Lc, Sl, Hl, Di, Ex,
Hu, Sa, Co, Lu) sits next to the visibility checkbox, and clipped layers show a `↳`.
Tapping the blend letter opens an inline accordion with an Opacity slider and the full
list of **18 GPU blend modes** (Normal, Multiply, Darken, Color Burn, Linear Burn,
Lighten, Screen, Color Dodge, Add, Lighter Color, Overlay, Soft Light, Hard Light,
Difference, Exclusion, Hue, Saturation, Color, Luminosity) implemented in the `#version
300 es` blend shader. Swiping a row left reveals **Lock | Dup | Del**. A pinned
**Background color** row at the bottom of the drawer opens the colour picker for the
canvas background and has its own visibility checkbox.

## Layer Options modal & layer naming

Tapping a layer opens an obsidian glass card (`#F21C1C1E`, 22dp corners, 1dp `#38383C`)
that springs in from 0.85 to 1.0 instead of the old grey `AlertDialog`. The actions sit
in a balanced two-column grid — Move Up | Move Down, Drawing Assist | Add Mask,
Group | Merge Down, Duplicate | Clear — with a full-width crimson Delete Layer pill and
a full-width blue **Done** pill, so nothing clips off the screen. New layers get unique
sequential names (`Layer 2`, `Layer 3`, ...) instead of repeating `Layer 1`, and the
drawer thumbnails are composited over a light checkerboard so black ink stays visible.

## Gallery: card taps & Select mode

Tapping an artwork card (or its thumbnail) opens the project straight away: the adapter
sets its own `OnClickListener` on both the card and the thumbnail image, and the
press-scale `OnTouchListener` always returns `false`, so the click fires on the first
tap. The `•••` button keeps its own listener for the context menu.

A **Select** pill sits next to `+` in the header: in Select mode every card shows a
tick badge and taps toggle it, a bottom bar shows `N selected` with **Cancel** and
**Delete (N)**, and Back leaves Select mode before closing the app.

## Gallery UI

A 56dp header pairs the 26sp `Gallery` title with a glowing 38dp `#0A84FF` + pill (spring
bounce on press). Artwork cards (`item_gallery_artwork.xml`) show the thumbnail
composited over white inside a 14dp card with a 1dp `#2C2C2E` hairline and elevation,
the bold title with a `•••` More button, and muted `2048 × 2048 px · dd/MM HH:mm`
metadata. Cards press to 0.96 and spring back with a haptic tick; opening a canvas uses
a fade transition (`overrideActivityTransition` on API 34+).

All gallery dialogs are custom glassmorphic cards (`#F21C1C1E`, 22dp corners, 1dp
`#38383C` border) over a `#80000000` dim: the artwork context menu (Duplicate, Share PNG,
Rename, Delete with 20dp vector icons), the rename modal (auto-focused rounded EditText
+ blue Save pill), the delete confirmation (dark Cancel + red Delete pills) and the
`+` New Canvas sheet (Screen Size, Square, 4K Ultra HD, A4 Print, Custom Canvas), each
springing in from 0.85 to 1.0. `AlertDialog` is no longer used anywhere in the gallery.

## Bundled brush assets (shapes + grains)

`app/src/main/assets/brushes/` ships 14 procedural 512x512 grayscale PNGs:

- **shapes/** — `charcoal_chunk`, `bristle_fan`, `watercolor_blotch`, `ink_splatter`,
  `chisel_felt`, `stipple_dots`, `foliage_leaf`, `cloud_puff`
- **grains/** — `cold_press_paper`, `canvas_weave`, `rough_graphite`, `pastel_chalk`,
  `halftone_screen`, `linen_fabric` (all seamless)

`BrushAssetLoader` scans both folders at startup, so any PNG dropped there appears
automatically: every shape becomes a preset in the **Imported / Custom** brush category
and both lists are offered as Shape / Grain pickers inside the Custom Brush Studio. The
brush fragment shader is dual-texture: `uBrushTex` carries the stamp alpha and
`uGrainTex` the tiled paper grain, so a light press shows grain while a hard press
fills in smoothly.

## Specialty brush categories

The Brush Library sidebar now scrolls through 12 categories: Sketching, Inking,
Painting, Calligraphy, Airbrushing, Luminance & FX, Manga & Screentones, **Textures**
(Tarraleah, Grunge Wall, Old Paper / Parchment, Crosshatch Ink, Dotted Stipple,
Woodgrain, Noise Sand), **Organics & Foliage** (Fern Leaf, Grass Blades, Tree Foliage,
Pine Needles, Snowflakes / Dust, Rain Streaks, Flower Petals), **Spraypaints** (Medium
Nozzle Spray, Fat Nozzle Drip, Flicks & Splatters, Fine Mist, Spatter Scatter),
**Retro & Comic** (60s Comic Halftone, Newsprint Wash, VHS Scanlines, Distressed Stamp,
Chalkboard Dust) and **Water & Elements** (Ocean Ripples, Billowing Clouds, Flame /
Ember, Lightning / Crackle, Starfield / Galaxy, Bubbles) — 30 new presets, 61 in total.
Their 256x256 tip and grain textures are generated lazily on the GL thread when a brush
is first picked, so the library opens instantly.

## Procreate 5-tab Actions popover

The Wrench popover is now a 320dp obsidian card with an icon tab bar — **Add | Canvas |
Share | Video | Prefs** — and a scrollable row list per tab.

- **Add**: Insert a Photo, Add Text, Cut, Copy, Paste.
- **Canvas**: Crop & Resize, Animation Assist, Page Assist, Drawing Guide, Edit Drawing
  Guide, Reference, 3D Painting, Manga Studio, Flip Canvas Horizontally, Rotate Screen,
  Reset View.
- **Share**: PSD, **PDF** (Android PdfDocument), **JPEG 95%**, PNG HD, Transparent PNG,
  **Multi-Page PDF** (one page per layer), **PNG Files (ZIP)** (ZipOutputStream),
  Animated GIF, Animated MP4.
- **Video**: Time-Lapse Replay, Export Time-Lapse Video.
- **Prefs**: Light Interface, Right-Hand Interface, Brush Cursor, Dynamic Brush Scaling,
  Rapid Undo Delay slider (0.1–1.5 s) and Selection Mask Visibility slider (0–100 %).

Also adds 10 classic **Organic** brushes — Rainforest, Snow Gum, Mountain Ash, Paper
Daisy, Swordgrass, Wildgrass, Twig, Reed, Bamboo, Sable (131 brushes in total).

### Brush Library layout

The Tune / Dynamics panel (`brushTunePanel`) is hidden by default so the brush list
fills the whole 420dp popover and 6–7 brushes are visible at once. A ⚙ button in the
header (or tapping the already-active brush a second time) toggles the Studio / Tune
panel (Tune & Dynamics curve, Dilution, Charge, Dual Brush, Streamline, Spacing, Taper,
Reset). Each row now stacks the bold 13sp brush name above a full-width 32dp white
curved stroke preview, so names are never truncated.

## Brush Library redesign

The popover keeps its `#F21C1C1E` obsidian glass card and adds a **🔍 Search** field
that filters every brush by name or category as you type. The sidebar now opens with
**Recent** (last 10 used brushes, persisted in SharedPreferences) where long-pressing a
row pins / unpins it, followed by the classic medium categories **Pencils, Pens, Inks,
Markers, Pastels, Oils, Gouache, Watercolors, Charcoals and Lettering** (39 presets —
6B Pencil, HB Pencil, Peppermint, Bruny, Derwent, Technical Pen, Studio Pen, Fine Liner,
Jaegar, Monoline, Syrup, Dry Ink, G-Pen, Maru-Pen, Tinderbox, Chisel Marker, Copic Broad,
Felt Tip, Soft Pastel, Oil Pastel, Chalk Dust, Round Oil, Oil Bristle, Impasto Palette,
Kombu, Velvet Gouache, Dry Gouache, Sanderling, Watercolor Wash, Wet Bleed, Scallop,
Mintbush, Willow Charcoal, Compressed Charcoal, Trevallyn, Brush Pen, Script, Calligraphy
Nib, Swift) and then the existing categories. Brush rows are dark `#262629` 12dp cards
with a white stroke preview, and the active brush card turns Procreate Blue.

## Four more specialty categories

The sidebar now also lists **Industrial & Tech** (Concrete Block, Brushed Metal, Hexagon
Tech Grid, Blueprint Line, Rusted Iron, Carbon Fiber), **Vintage & Woodcut** (Linocut
Print, Woodblock Grain, Letterpress Ink, Engraving Hatch, Distressed Roller),
**Abstract & FX** (Prism Ribbon, Glitch Blocks, Ink Bloom, Crystal Shards, Stitch /
Chain) and **Portrait, Hair & Fur** (Skin Pores, Fine Hair Strands, Fluffy Fur, Feather
Plume, Dragon / Fish Scales) — 21 more presets, 82 brushes in total. Their 256x256
procedural tip and grain textures are generated lazily on the GL thread when first
selected.

### Multi-track timeline

With **Multi-Track View** on, `AnimationTimelineView` switches to stacked lanes
(`applyLanes`): one lane per layer group (ungrouped frames get their own), each labelled
`Track N: Group X`, drawn with the same frame width and a shared horizontal scroll so
the frame columns stay vertically aligned. The timeline grows from 76dp to 136–168dp,
tapping a lane frame activates that layer, and during playback
`applyMultiTrackFrame(index)` shows each lane's frame at the current index and hides
the rest so Character + FX + Background animate together.

## Procreate Dreams animation upgrades

- **Keyframe easing curves**: every keyframe carries its own curve — Linear, Ease In,
  Ease Out, Ease In-Out and Elastic / Bounce — cycled from the easing row in the
  keyframe editor and applied in `KeyframeAnimator.sample`.
- **Batch frame tools** in the Frame Options popover: Copy Frame / Paste Frame (layer
  clipboard), Reverse Frames and a Multi-Track View toggle.
- **Export Transparent Frames (ZIP)**: renders every frame with the background hidden
  and writes numbered lossless PNGs (`frame_001.png`, ...) into one ZIP via
  `ZipOutputStream`.

## Animated camera track

**Camera Track** in the Animation Settings popover turns on a 16:9 CAM viewfinder
overlay and a small bar with **◆ Set Camera Keyframe** and **Impact Shake**.
A keyframe stores the current zoom, pan and rotation at the timeline frame;
`CameraTrackManager.sample(frame)` interpolates between keyframes with cubic
ease-in-out, and `Impact Shake` adds a 4-frame decaying ±18 px impulse. The renderer
applies the sampled transform (composed around the canvas centre) both on screen during
playback and inside `renderFrameForExport`, so MP4 and GIF exports bake in every zoom,
pan, tilt and shake.

## Manga Studio pack

Canvas Actions (wrench) ▸ **Manga Studio** opens a bottom capsule with **Panel Cutter**,
**Speed Lines**, **Speech Bubbles**, **Screentones** (jumps to the Manga brush category)
and **Page Border**, plus Apply (✓) / Close (✕). Every tool renders into its own
"Manga" layer through the text-layer pipeline (`mangaBegin` / `mangaPreview` /
`mangaApply`), so undo and layer compositing work unchanged.

- **Panel Cutter** (`MangaPanelTool.kt`): keeps a list of panel polygons starting from
  the 32 px page frame. Every knife drag clips each crossed polygon against two half
  planes offset ±8 px (a 16 px white gutter), with near-horizontal / near-vertical cuts
  (< 8°) snapping to 0° / 90°. The borders are re-rendered from the polygons — white
  fill plus a 4 px black ink border — so `+` and `T` gutter intersections merge cleanly
  with no overlapping cross-lines, and cuts can be repeated without limit. **Page
  Border** resets the frame.
- **Speed Lines**: Radial Focus Burst, Parallel Speed Lines and Dramatic Flash with
  density (20–200), inner safe radius and thickness sliders; drag to move the focal
  crosshair, live preview updates as you go.
- **Speech Bubbles**: Classic Oval, Thought Cloud, Spiky Shout and Narration Box with a
  white fill, black ink outline and tail pointer; drag to place, Apply bakes it.
- **Manga & Screentones** brush category: G-Pen (Manga Inker), Maru-Pen (Fine Detail),
  Screentone 20%, Screentone 50% and Crosshatch & Gradient Tone (bundled 512 px
  screentone pattern assets).

## Selection & Transform bottom bars

Both bars are full-width capsules (`#F21C1C1E`, 22dp corners, 8dp screen margin) built
from a `BottomPill` style: 40dp min height, 11sp bold, `singleLine` + `maxLines=1` +
`ellipsize=none` with 10dp padding, so no label ever wraps. In the Transform bar
**Cancel (✕)** (red-tinted) and **Apply (✓)** (`#0A84FF`) are pinned at the two ends and
the Uniform / Distort / Warp / Flip H / Flip V / Duplicate / Cut pills live in a centred
`HorizontalScrollView`. The Selection bar scrolls Lasso / Rect / Wand / Invert / Fill
next to a 72dp-wide Feather slider and Select All. Pills are not focusable in touch mode
and fire on the first tap with a CLOCK_TICK haptic and a blue selected highlight.

The composite now destination-outs the selection mask from the active layer before
drawing the floating selection, so a Distort / Warp preview can never show the unwarped
pixels as a ghost copy underneath.

## Live stroke stabilisation

Every incoming touch sample (including `getHistoricalX/Y`) passes through a 3-stage
pipeline in `StrokeStabilizer` before the Catmull-Rom interpolation:

1. **Velocity-adaptive One-Euro filter** — removes finger tremor at slow speeds while
   staying lag-free on fast sweeps.
2. **Virtual pull-string** — the nib only advances once the finger pulls a taut string
   of radius `0..28dp` (scaled by the stabilizer level), killing kinks and wobbly corners.
3. **Moving-window smoothing** — a 4-point weighted window removes polygonal segments.

On lift the remaining string distance is caught up smoothly so the stroke ends under
the finger. The **Stabilizer** button in the top toolbar opens a popover with
**Off (0%) / Soft (35%) / Inking (70%) / Max Calligraphy (95%)** plus a fine-tune
slider. Out of the box every brush carries a 35% motion filter and Inking / Calligraphy
brushes 75%.

## QuickLine & QuickCurve

Hold the finger still for 350 ms at the end of a stroke and the raw stroke is replaced
by a snapped shape (the renderer restores the pre-stroke layer snapshot, so there is no
ghosting): a **Line** for straight strokes, a **quadratic Bezier Arc** when the stroke
bends consistently to one side (control point fitted so the curve passes through the
bulge, verified with an RMS fit), or a Circle / Ellipse / Rectangle / Triangle when the
stroke closes. A CLOCK_TICK haptic and a top pill announce the result.

While the finger is still down the endpoint follows it live (the arc re-samples through
its control point); touching a second finger locks the line angle to 15 degree steps.
Lifting the finger bakes the shape into the active layer and pushes it to Undo.

## Step 16: pressure curve, colour harmony & palettes, snapping, full-screen

- **Dynamics tab** in the Brush Library: a 180x120dp response-curve graph with three
  draggable handles, baked into a 256-entry LUT that `StrokeInterpolator` applies to
  stylus pressure (or the finger velocity fallback).
- **Colour popover tabs** — Disc / Classic / Harmony / Palettes. Harmony draws live
  linked reticle dots on the hue ring for Complementary, Split Complementary,
  Analogous, Triadic and Tetradic; Palettes stores named swatch palettes (Default,
  Skin Tones, Neon Cyberpunk, Pastel, `+ New Palette`) in SharedPreferences JSON.
- **Magnetic snapping** in Transform mode: the selection snaps to the canvas centre
  lines (golden `#FFD60A` guide) and rotations snap to 0 / 45 / 90 / 180 degrees, with a
  CLOCK_TICK haptic.
- **Four-finger tap** toggles distraction-free full-screen mode: the toolbar and
  sidebars slide away, a pill reads "Full Screen — 4-Finger Tap to Exit" and a small
  translucent restore button stays in the corner.

## Step 15: QuickMenu, Page Assist, preferences, icon

- **Radial QuickMenu** — a 220dp obsidian wheel with six slices (Flip Horizontal, Clear
  Layer, Merge Down, New Layer, Copy / Duplicate, Reset View) that springs in from 0.75
  to 1.0. Open it with a quick tap on the middle Modify (eyedropper) button — holding it
  still triggers the eyedropper — or with a four-finger tap on the canvas. Tap a slice or
  flick towards one and release; long-press a slice to reassign its action.
- **Page Assist** — Canvas Actions ▸ Page Assist shows a bottom Page Strip where each
  top-level layer is a page: tap to flip, long-press to move up / down / delete,
  `+ New Page` adds one.
- **Prefs** (Canvas Actions) — Left-Handed Interface mirrors the size / opacity sidebar
  to the right edge, Dynamic Brush Scaling keeps the stroke width constant in screen
  pixels at any zoom, and Canvas Horizontal Flip mirrors the viewport (scaleX = -1).
- **Branding** — adaptive vector launcher icon (`mipmap-anydpi-v26`) with an obsidian
  `#121214` background and a cyan → violet → magenta → gold brushstroke ribbon, plus a
  vector fallback for API 24-25 and a dark `#121214` window background.

## Step 14: custom brushes, layer groups & masks, PSD export

- **Custom brush creator** — the `+` button at the top of the Brush Library opens a
  Brush Studio dialog: import a PNG or capture the current selection (converted to a
  256x256 high-contrast grayscale stamp), pick a grain (Smooth, Canvas, Paper, Noise,
  Halftone), then tune name, Spacing, Scatter, Rotation Jitter, Streamline and Size
  Taper with a live test pad. Saved brushes live in `filesDir/custom_brushes/` under the
  new **Imported / Custom** category.
- **Layer groups** — Layer Options ▸ Group puts a layer into a folder with the layer
  below it; the drawer shows a Group header with an expand/collapse arrow (long-press
  toggles the folder's visibility). While Animation Assist is on, a group is composited
  as a single animation frame.
- **Non-destructive layer masks** — Layer Options ▸ Add Mask attaches a 2048x2048 mask
  FBO initialised to white. "Paint on Mask" routes brush strokes into it as greyscale
  (black hides, white restores, grey is semi-transparent) and the blend shader applies
  `finalAlpha = layerAlpha * maskLuminance` at composite time.
- **Export Layered .PSD** (Wrench) writes a spec-compliant Photoshop file in pure
  Kotlin: `8BPS` header, RGB 8-bit, one record per layer (bounds, name, opacity,
  visibility, blend key `norm`/`mul `/`scrn`/`over`/`lddg`/`div `, PackBits RLE R/G/B/A
  channels) plus a flattened RLE composite, saved to `Documents/ProBrushStudio` with a
  Share dialog.

## Animated GIF export & keyframe tweening

**Export Animated GIF** sits next to Export Animation (MP4) in the Animation Settings
popover and the Wrench menu. `GifEncoder` is a dependency-free GIF89a writer: a 6x6x6
web-safe cube plus a 39-step grey ramp as the 256-colour palette, a NETSCAPE2.0 block
for infinite looping, a Graphic Control Extension per frame with a delay of `100 / fps`
centiseconds, and variable-width LZW image data in 255-byte sub-blocks. Frames are
streamed straight from the renderer (480x480) and saved to `Pictures/ProBrushStudio`
through `MediaStore.Images.Media`, ending in a Share dialog.

**Keyframe Mode** (Animation Settings) turns the timeline into a tween editor: tap a
frame to drop a ◆ keyframe for that layer, then set Translation X / Y, Scale, Rotation
and Opacity in the five-slider editor. Keyframes interpolate (linear or ease-in-out)
between frame indices; the renderer applies the sampled transform through an inverse UV
matrix in the blend shader, so playback moves the layer on the GPU without redrawing
any frame.

## 3D PBR painting mode

Canvas Actions ▸ **Import .obj Model** (system file picker) or **Load Sample 3D Model**
(built-in 48x32 sphere). `ObjModelLoader` parses `v` / `vt` / `vn` / `f` (triangles and
quads), generates spherical UVs when `vt` is missing, centres the mesh and rebuilds
smooth normals.

`Model3DViewer` is its own GLES 3.0 surface: a Cook-Torrance GGX PBR shader (GGX
distribution, Smith geometry, Schlick fresnel, key + rim studio lights, procedural
environment reflection, ACES-ish tone map) samples three 2048x2048 channel FBOs —
albedo, roughness and metallic — created by `PbrLayerManager`. One finger raycasts the
mesh (Möller–Trumbore) and stamps brush dabs at the hit UV into every enabled channel;
two fingers orbit / pinch-zoom the camera. The **Material** button opens the 3-channel
picker (Color / Roughness / Metallic toggles, Brush Roughness and Brush Metallic
sliders, and the Glossy Gold / Brushed Steel / Matte Clay / Satin Plastic / Chrome
presets); **2D Sheet** shows the flat albedo texture sheet.

## Step 13: tone curves, GPU filters, distort & mesh warp

- **Curves** (Adjustments) — a bottom card with an interactive tone-curve graph and
  RGB / R / G / B channel tabs; up to 5 draggable control points per channel, tapped
  onto the diagonal. The curve is baked into a 256x1 `GL_RGBA8` lookup texture and the
  `CURVES_FRAGMENT_SHADER` maps every pixel through it live.
- **Gradient Map** — luminance → 3-stop palette (Cyberpunk Neon, Golden Sunset,
  Vintage Sepia, Emerald Matrix, Crimson Noir, Arctic Ice) with an Intensity slider.
- **Chromatic Aberration** — radial RGB split with Displace and Falloff sliders.
- **Comic Halftone** — anti-aliased comic dots with Dot Size and Contrast sliders.
- All four reuse the non-destructive adjustment session (Before/After, Reset, Cancel,
  Apply) and the same 256-LUT / shader pipeline.
- **Transform bar modes**: `Uniform`, `Distort` (drag the 4 bounding-box corners
  independently) and `Warp` (4x4 / 16-point mesh — drag any intersection). The floating
  selection is drawn through `MeshWarpRenderer` as an 18-triangle mesh.

## Motion system

Every transition is physics based (`androidx.dynamicanimation:dynamicanimation:1.0.0`):
popovers morph out of their toolbar icon (scale 0.82 → 1, alpha 0 → 1, bouncy spring on a
hardware layer), the layers drawer slides on `translationX`, the animation timeline
slides on `translationY`, and icon buttons get a 0.92 micro-bounce with a CLOCK_TICK
haptic. The HUD fades out with an 8dp upward shift while drawing.

On the canvas: two-finger panning carries momentum that decays to a stop, a fast pinch
inward springs back to the centred fit, renders are posted on the Choreographer vsync,
and `preferredDisplayModeId` requests the highest refresh rate (90/120 Hz). The brush and
opacity sliders spring their thumb to 1.25× while dragging, and the animation frame strip
is a custom view with a spring-animated selection ring.

## Brush Library (26 brushes, 6 categories)

The Brush Library popover is a 340×420 Procreate split-column card: a 115dp dark
category sidebar on the left (Sketching, Inking, Painting, Calligraphy, Airbrushing,
Luminance & FX) and the brushes of the selected category on the right, each with a live
curved stroke preview, plus the Streamline / Spacing / Taper quick-tune sliders.

Every brush is fully procedural: `BrushTextureGenerator` renders a 256×256 stamp on the
GL thread from a `uKind` switch with 19 stamp kinds (pencil, ink, chisel, airbrush,
watercolour, charcoal, pastel, dry ink, bristle, flat, gouache, nozzle, hard air,
spray, glow, bokeh, smoke, script nib, marker), and the preset drives size, opacity,
flow, spacing, hardness, scatter, rotation jitter, grain, wet edge, streamline, taper
and pressure response.

## Step 9: gallery, projects, canvas sizes

`GalleryActivity` is the launcher: a 2-column dark grid of saved artworks (thumbnail,
title — tap to rename, `2048 × 2048 px`, last modified). Long-press a card for
**Duplicate / Share PNG / Rename / Delete**. The top-right **+** opens the canvas
presets: Square 2048×2048, Screen 1080×2400, 4K 3840×2160, A4 2480×3508 and a Custom
size dialog clamped to `min(GL_MAX_TEXTURE_SIZE, 4096)`.

Each project lives in `filesDir/projects/<projectId>/`: `project.json` (width, height,
background, active layer index, per-layer id / name / isVisible / opacity / blendMode /
alphaLock / isClipped), `layer_<id>.png` per layer and `thumbnail.png`. The canvas is
saved on `onPause()`, when tapping the **Gallery** button (far-left of the toolbar) and
on Back; the layer PNGs are uploaded back into their FBOs after the surface is created.

## Step 10: time-lapse + liquify

**Time-Lapse** (Canvas Actions ▸ TIME-LAPSE). After every stroke, tool switch, transform
or adjustment the renderer renders the composited artwork at 720x720 and reads it back;
`TimeLapseRecorder` appends it as a compact JPEG (`filesDir/projects/default/timelapse/`)
on a worker thread. **Time-Lapse Replay** plays the frames in a dialog with a scrub
slider and Play/Pause; **Export Time-Lapse (MP4)** encodes them at 30 FPS with
`MediaCodec` (H.264, YUV420 from the ARGB frames) + `MediaMuxer`, saves to
`Movies/ProBrushStudio` through `MediaStore.Video.Media` and offers Share.

**Liquify** (Adjustments ▸ Liquify). Clones the layer into the warp buffers and warps
in `#version 300 es` with a displacement shader: **Push** (drag along the stroke),
**Twirl**, **Pinch** and **Expand**, with Size and Strength sliders, Reset, Cancel and
Apply. Each dab is a ping-pong pass; Apply keeps the warped texture (undo restores the
original), Cancel restores the snapshot and drops the undo entry.

## Step 8: photo import, reference window, drawing guides

All three live in the Canvas Actions (wrench) popover.

- **Insert a Photo** — `ActivityResultContracts.GetContent("image/*")`; the image is
  decoded with `inSampleSize` and scaled to at most 2048 px, uploaded as a
  `GL_TEXTURE_2D` onto a new layer above the active one, then lifted straight into the
  Step 6 transform box so it can be moved / scaled / rotated before Apply.
- **Reference** — a draggable, resizable dark card (`#F21E1E20`, 16dp, `#2C2C2E` border)
  with two modes: **Canvas** (live 256x256 overview of the composited artwork, refreshed
  every 700 ms) and **Image** (a picked photo with pinch-zoom / pan inside the card and
  a tap eyedropper that sets the brush colour). Close with the ✕ on its title bar.
- **Drawing Guide / Edit Drawing Guide** — a screen-space overlay (never baked into a
  layer or the PNG): **2D Grid**, **Isometric** (30°/150°) and **1-Point Perspective**
  with a draggable vanishing point, plus a bottom bar for grid size, opacity and colour.
  Guides follow pan / zoom / rotation because they are drawn through the camera matrix.

Back closes the guide editor, then the reference window, then any popover, before the
double-back exit.

## Colour adjustments (Step 7)

The Adjustments (magic wand) icon opens a popover with **Hue, Saturation, Brightness**,
**Color Balance**, **Gaussian Blur**, **Bloom (Glow)** and **Sharpen**.

Every adjustment is non-destructive: the active layer is cloned into `adjSourceTex`,
an undo entry is pushed, and each slider move re-renders a `#version 300 es` shader
from that untouched source into the layer.

- **HSB / Color Balance** — un-premultiply → RGB↔HSV → hue (`±180°`), saturation
  (`0–200%`), brightness (`±100%`) → additive colour balance → re-premultiply; fully
  transparent pixels stay zero (no dark fringes).
- **Gaussian Blur** — two-pass separable blur (horizontal into a ping-pong FBO, then
  vertical into the layer), normalised 17-tap kernel, radius up to 64 px, linear
  sampling offsets, premultiplied-safe.
- **Bloom (Glow)** — threshold extract of the highlights → horizontal + vertical blur
  (Size) → additive/screen composite back over the source with Burn strength.
- **Sharpen** — 3x3 unsharp mask, amount 0–100%, result clamped to the alpha so
  premultiplied edges stay valid.

The bottom capsule shows the sliders with live readouts, a **Before** toggle, **Reset**,
**✕ Cancel** (restores the snapshot and drops the undo entry) and **✓ Apply** (bakes the
preview; undo restores the original). Toolbar and sidebar hide while adjusting, the
canvas ignores touches, and Back cancels the adjustment.



The Adjustments (magic wand) icon opens a popover with **Hue, Saturation, Brightness**,
**Color Balance** and two disabled "coming soon" rows (Gaussian Blur, Bloom).

Picking one starts a non-destructive session: the active layer is cloned into
`adjSourceTex` and an undo entry is pushed. Every slider move re-renders the
`ADJUST_FRAGMENT_SHADER` (`#version 300 es`) from that untouched source into the layer:
un-premultiply → RGB↔HSV → hue shift (`±180°`), saturation (`0–200%`), brightness
(`±100%`) → additive colour balance (cyan/red, magenta/green, yellow/blue) →
re-premultiply, with fully transparent pixels left at zero so no dark fringes appear.

The bottom capsule shows the three sliders with live readouts, a **Before** toggle
(swaps the preview back to the original source), **Reset**, **✕ Cancel** (restores the
snapshot and drops the undo entry) and **✓ Apply** (bakes the preview, undo restores
the original). The toolbar and sidebar hide while adjusting and the canvas ignores
touches; Back cancels the adjustment.

## Selection & Transform

The Selection icon (dashed square, left of the toolbar) switches to `ToolMode.SELECTION`
and shows the bottom pill: **Lasso**, **Rect**, **Select All**. The marquee is drawn on
the overlay with animated marching ants (`#38BDF8` + white dashes).

On release the polygon is rasterised into a mask with the **stencil buffer** (even-odd
fan), the masked pixels are lifted from the active layer into `selTex`
(`layer * mask`) and erased from the layer. The blue bounding box then floats with 8
resize handles + a rotation handle: drag inside to move, a handle to scale, the top
handle to rotate, or pinch/twist with two fingers. The bottom action bar offers
**Flip H / Flip V / Duplicate / Cut / ✓ Apply / ✕ Cancel**. Apply bakes the transformed
texture back into the layer (the undo snapshot was pushed when the pixels were lifted);
Cancel restores the layer and drops the entry.

## Back button & drawer

`MainActivity` extends `ComponentActivity` and registers an `OnBackPressedCallback`
on `OnBackPressedDispatcher` (the single AndroidX dependency). Back closes whatever is
open — an active selection/transform, the layer options dialog, the colour / brush
library / canvas-actions popovers, or the layers drawer — and only exits the app on a
double back press ("Press back again to exit").

The layers drawer has a ✕ button in its header, a dimmed scrim behind it that closes
the drawer on tap, and the panel itself is clickable/focusable so touches never leak
through to the canvas.

## UI (Procreate-style)

* **Top toolbar** — edge-to-edge 44dp translucent obsidian bar (`#E61C1C1E`) that never
  overlaps: it sits in a `HorizontalScrollView` with `fillViewport`, so the left and
  right groups spread apart on wide screens and scroll on very narrow ones. 22dp vector
  icons (`res/drawable/ic_*.xml`) with `CLOCK_TICK` haptics: left — Canvas actions
  (Clear / Export PNG / Reset View), Adjustments, Selection, Undo, Redo; right — Brush
  library (active), Smudge, Eraser, Layers and the 28dp colour disc.
* **Left capsule** — 38dp translucent pill (`#CC1E1E20`, 1dp `#2C2C2E` border) with the
  size slider, a 28dp eyedropper square and the opacity slider. Dragging the size
  slider shows a translucent ring at the screen centre (the real on-screen diameter)
  with a `24% · 31 px` pill; the opacity slider shows its percentage.
* **Eyedropper** — tap the square, then touch the canvas: a loupe follows the finger
  and the renderer reads the composited pixel (`glReadPixels` on the composite FBO,
  un-premultiplied); lifting the finger applies the colour to the brush and the disc.
* **Colour popover** — anchored below the colour disc: hue ring + saturation/brightness
  disc, live `#RRGGBB · RGB` readout and two rows of swatches (recent + saved).
* **Auto-hiding HUD** — a stroke fades the toolbar and capsule out (150 ms) and fades
  them back in on finger lift (200 ms).
* **Gestures** — two-finger tap = undo, three-finger tap = redo (with a haptic tick and
  a fleeting "Undo" / "Redo" pill); a quick pinch-in springs the canvas back to fit
  (`OvershootInterpolator`).
* **Workspace** — matte charcoal `#121214`, a white default background layer and a
  soft drop shadow drawn around the canvas so the artwork floats.

## Signing (same key on every build)

`app/keystore/probrush.jks` (PKCS12, alias `probrushkey`, store/key password
`android123`, `CN=ProBrushStudio, OU=Dev, O=ProBrush, L=City, S=State, C=IN`) is
committed and wired into `signingConfigs` for both `debug` and `release`, so every
APK from GitHub Actions is signed with the same certificate
(SHA-256 `59:64:10:C3:…:B7:36`) and installs over the previous build without
uninstalling. The workflow prints that fingerprint before building.

## How the engine works

### Layers and canvas
The stack is a `LayerManager` list: a non-destructive **Background** layer (solid
colour, visibility toggle + colour picker) at the bottom, then up to 16 paint layers.
Each paint layer owns a 2048×2048 `RGBA8` texture + FBO; layers start transparent and
the background colour is composited underneath, so erasing really erases.

### GPU compositor
`CanvasRenderer.compositeLayers()` walks the stack bottom to top with two 2048×2048
ping-pong FBOs. Every pass reads the accumulated result (`uDst`) and the layer texture
(`uSrc`) and writes the blended result into the other FBO with the blend shader:

* Normal, Multiply, Screen, Overlay, Add (Linear Dodge) and Color Dodge, computed in
  un-premultiplied colour and re-composited with the W3C source-over formula
* each layer's `opacity` scales the source alpha
* a layer with **Clipping Mask** (`isClipped`) is limited to the alpha of the layer
  below (`uMask`, `uUseClip`); a hidden layer also hides everything clipped to it
* **Alpha Lock** keeps a layer's existing alpha while painting: the dab pass uses
  `glBlendFuncSeparate(GL_DST_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ZERO, GL_ONE)`, so the
  destination alpha caps the paint and never changes

The final composite texture is what the screen pass samples.

### Strokes
`CanvasGLSurfaceView` reads `MotionEvent` samples — including
`getHistoricalX/Y/Pressure` — maps them to canvas space with the inverse of the
camera matrix, and feeds them to `StrokeInterpolator`.

`StrokeInterpolator` keeps the last four points. When a new point arrives the
segment between the two previous points is sampled as a **uniform Catmull-Rom
spline** (the outer neighbours are the control points). A walker carries the
leftover distance from segment to segment, so a dab is dropped exactly every
`spacing × brushSize` canvas pixels along the path. Each dab becomes 8 floats:

```
[x, y, radius, rotation, alpha, seed, 0, 0]
```

### Instanced rendering
One quad, one instance per dab, drawn with `glDrawArraysInstanced` (attribute 0 is
the quad, attributes 1–5 are the per-instance data with `glVertexAttribDivisor(…,1)`).
The vertex shader rotates/scales the quad about the dab centre; the fragment shader
samples the procedural brush texture:

* `R` = soft airbrush falloff (full core, long soft edge, zero at the rim)
* `G` = subtle grain, re-sampled at a per-dab offset so every dab has its own grain

Both channels are generated on the GPU into a 256×256 texture by a shader pass
(`BRUSH_TEX_FRAGMENT_SHADER`), not loaded from a file.

Blending is premultiplied:
* paint → `glBlendFuncSeparate(ONE, ONE_MINUS_SRC_ALPHA, …)`
* eraser → `glBlendFuncSeparate(ZERO, ONE_MINUS_SRC_ALPHA, …)`

### Camera and gestures
`Camera2D` holds centre / zoom / rotation. The view matrix is
`NdcFromScreen · T(screenCentre) · R(rotation) · S(fitScale·zoom) · T(−centre)`;
touch points are unprojected with `Matrix.invertM` of that matrix.

* two fingers: pan + pinch-zoom + rotate, all around the focal point — the canvas
  point under the old focal is kept under the new focal (`Camera2D.applyGesture`)
* two-finger tap → undo, three-finger tap → redo (a tap must be < 350 ms and move
  less than the touch slop; the first finger's pending dot is discarded when a
  second finger lands, so the tap never paints)
* a single tap drops one dab

### Undo / redo
`UndoManager` is layer-aware. Each history entry is one of: a pixel change on one
layer (stroke or clear), a layer add, or a layer delete. Snapshots are GPU textures
of the affected layer captured with `glCopyTexSubImage2D` (no CPU readback) and
restored with a full-screen blit; deleting a layer also stores its name, opacity,
blend mode, alpha lock and clip flag so undo recreates it exactly. One snapshot is
16 MB at 2048², so the number of live snapshots across both stacks is capped
(default 8, oldest dropped first).

### Layers drawer
The **Layers** button (top-right) toggles a translucent drawer on the right: a `+`
button adds a layer above the active one, and every row shows the live thumbnail
(refreshed when a stroke ends), the name, the blend mode / opacity line and the
visibility checkbox. Tapping a row selects the layer and opens its quick options:
opacity slider, blend mode spinner, Alpha Lock, Clipping Mask, Clear, Duplicate,
Delete and Move Up / Move Down. Tapping the Background row opens its colour picker.

### Threading
Touch handling, the camera and the HUD live on the UI thread. Everything that
touches GL — stroke start, dab batches, undo, redo, clear, release — is handed to
the render thread with `queueEvent`, which preserves order (the undo snapshot is
always taken before the first dab of that stroke). The render mode is
`RENDERMODE_WHEN_DIRTY`; the view calls `requestRender()` after every change.

## Brush parameters

`BrushSettings` (in `StrokeInterpolator.kt`): `size` (diameter, canvas px),
`opacity`, `flow` (per-dab alpha), `spacing` (fraction of diameter), `jitter`
(position, fraction of radius), `rotationJitter`, `grain`, `pressureEnabled`,
`eraser`, `color`.

Pressure is the stylus pressure when a stylus is used, otherwise a velocity-based
value (faster = thinner and lighter). It modulates both dab radius and alpha.

## Known limits

* Opacity is applied per dab (`opacity × flow × pressure`); a true Procreate-style
  "opacity caps the whole stroke" would need a separate stroke buffer and a merge
  pass.
* Undo snapshots are full-canvas textures (16 MB each), not tiles.
* No layers yet — a single canvas texture.
