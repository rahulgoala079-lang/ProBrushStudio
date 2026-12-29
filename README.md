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
| `StrokeInterpolator.kt` | `BrushSettings`, Catmull-Rom spline, spacing walker, dab instance builder |
| `UndoManager.kt` | Layer-aware GPU snapshot undo/redo (pixels, layer add, layer delete) |
| `BrushPreviewView.kt` | Overlay: live brush-size ring + "% · px" pill, opacity percentage pill |
| `ProSlider.kt` | Vertical Procreate slider (tapered thumb) for size and opacity |
| `ColorDiscView.kt` | 28dp circular active-colour disc with the 1.5dp white ring |
| `ColorPickerView.kt` | Hue ring + saturation/brightness disc for the colour popover |
| `LoupeView.kt` | Eyedropper loupe (top half = new colour, bottom half = previous) |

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
