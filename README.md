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
| `MainActivity.kt` | HUD wiring, immersive dark UI, HSV colour dialog, live size preview |
| `activity_main.xml` | Top bar (Undo / Redo / Clear / Eraser / Color) + left sidebar sliders |
| `CanvasGLSurfaceView.kt` | GL surface, `Camera2D`, touch + gesture handling, inverse-matrix unprojection |
| `CanvasRenderer.kt` | GLES 3.0 setup, canvas FBO, shaders, instanced dab rendering, screen pass |
| `StrokeInterpolator.kt` | `BrushSettings`, Catmull-Rom spline, spacing walker, dab instance builder |
| `UndoManager.kt` | GPU texture snapshot undo/redo stack |
| `BrushPreviewView.kt` | Overlay that draws the live brush-size circle |
| `ColorWheelView.kt` | HSV wheel (hue around the rim, saturation from the centre) |

## How the engine works

### Canvas
A 2048×2048 `RGBA8` texture attached to an FBO. It starts fully transparent and is
shown over a checkerboard, so erasing really erases (Procreate behaviour).
Every fragment written to it is premultiplied.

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
`UndoManager` keeps a stack of GPU textures. `pushUndoSnapshot` copies the canvas
framebuffer into a snapshot texture with `glCopyTexSubImage2D` (no CPU readback),
`undo`/`redo` blit a snapshot back with a full-screen quad. One snapshot is 16 MB
at 2048², so the number of live snapshots is capped (default 6).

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
