# kfx design

Accepted on 2026-12-24. Steps 1 and 2 of the [order of work](#order-of-work) are done. The rest describes what is planned, so
code samples can show API that doesn't exist yet.

## Goals

- Backends for Vulkan, Metal, Direct3D 12 and WebGPU.
- Kotlin/Native first.
- Shaders are written once, in Slang.
- Memory efficiency and speed come first in the hot path.
- A pleasant Kotlin API, with automatic barriers.
- Use an existing binding if it's up to date. Otherwise write one.
- Light: few dependencies, and tests only for critical parts and logic.
- A project of its own. tortis is the first user, not the only one.

Not goals: a render graph, materials, asset loading, math types, windows and input. An application passes a native
window handle. tortis brings its own render graph, as Bevy does.

## Targets and backends

| Backend | Kotlin targets | Binding | Baseline |
|---|---|---|---|
| Vulkan | `mingwX64`, `linuxX64` | `io.technoirlab.vulkan:volk-kotlin` | 1.3: dynamic rendering, synchronization2, timeline semaphores |
| Metal | `macosArm64`, later iOS | `platform.Metal`, part of Kotlin/Native | Metal 3 |
| Direct3D 12 | `mingwX64` | Our own, by cinterop on the C interface of `d3d12.h` | Feature level 12_0 |
| WebGPU | `wasmJs`, in the browser | Our own, a small set of external declarations | What browsers ship |

- Kotlin/Native can't run in a browser, so WebGPU needs the `wasmJs` target. That's why no type from cinterop may appear
  in the common API. The same rule keeps a JVM backend possible.
- WebGPU is the smallest common feature set. The API core is what WebGPU can do. The rest is optional and is asked for
  when the device is created: bindless textures, `multiDrawIndirectCount`, timestamps, later ray tracing.
- Coordinates follow WebGPU everywhere: Y points up in clip space, and depth goes from 0 to 1. Vulkan gets a flipped
  viewport.

### Why the raw Vulkan layer

`vulkan-kotlin` has two published layers. The upper one has convenient classes, but common calls take a `List` and build
others: `bindDescriptorSets` maps handles into a new list and allocates native memory each time. It also has no ray
tracing. The lower one, `volk-kotlin`, is plain cinterop over the full Vulkan headers and loads functions with volk.
kfx uses the lower one everywhere, so that there is one style and one source of handles.

## Modules

| Module | Contents |
|---|---|
| `kfx-core` | The API, resource pools, allocators, state tracking, command stream. Common code, no GPU calls |
| `kfx-vulkan`, `kfx-metal`, `kfx-d3d12`, `kfx-webgpu` | One backend each |
| `kfx-slang` | A build of its own, with the Gradle plugin: compiles shaders and generates Kotlin for their parameters |
| `samples` | A triangle, then sprites |

An application depends on the backends that it wants. Slang isn't needed at run time.

## The API

```kotlin
val device = Device(VulkanBackend)
val surface = device.surface(windowHandle)

val pipeline = device.renderPipeline(SpriteShader, surface.format, Blend.Alpha)
val sprites = device.buffer(COUNT * SpriteShader.Sprite.SIZE, "sprites")
val scene = SpriteShader.scene(device, sprites, atlas, device.sampler())

device.frame(surface) { target ->
    write(sprites, COUNT * SpriteShader.Sprite.SIZE) { memory ->
        val writer = SpriteShader.Sprite(memory)
        for (i in 0 until COUNT) writer[i].position(x[i], y[i])
    }
    render(target, clear = Color.Black) {
        pipeline(pipeline)
        bind(scene) { memory -> SpriteShader.Scene(memory).camera.viewProjection(matrix) }
        draw(vertices = 6, instances = COUNT)
    }
}
```

- `frame`, `render`, `write` and `bind` are `inline`, so their blocks cost nothing.
- `SpriteShader` is generated from the shader: a function for each bind group, and a writer for each struct. So the
  types and the order of resources are checked by the compiler. That a group fits the pipeline is checked when binding.
- The plain data of a bind group is given when binding it. The group itself never changes.
- Buffers have no usage flags, because Vulkan drivers don't use them. A texture says whether passes can draw to it.
- Vertices come from storage buffers. There are no vertex buffers.

### Handles and lifetime

`Buffer`, `Texture` and the like are value classes around a `Long`: an index into a pool and a generation. The pools
store descriptions in primitive arrays. So handles cost no allocation, and using a destroyed one is detected.
A value class is boxed in a `List`, as `T?` and as an interface. Hot functions therefore take none of these.

Kotlin has no destructors, so resources are destroyed explicitly. `destroy` is safe while the GPU still uses the resource:
it is freed once the frame is done. Closing the device destroys what is left.

## Memory

- **GPU memory:** blocks of 64 MiB per memory type, divided by our own allocator. It's a small amount of bookkeeping on
  `IntArray`s, needs no GPU to test, and is shared by the backends that place resources themselves. VMA would need C++
  and only covers Vulkan. Resources of more than half a block get memory of their own.
- **Uploads:** two rings of mapped memory, with a part for each of the two frames in flight. Uniform data is in memory of
  the GPU, and has a fixed size because bind groups refer to it. What is copied to buffers and textures is in memory of
  the CPU, and grows when a frame needs more.
- **Kotlin heap:** no allocation in a frame once it's warm. A test checks this for the sample scene.

### Rules for the hot path

Measured on 2026-12-24, 30,000 floats, Kotlin 2.5.0, `mingwX64`, `-opt`, Ryzen 5 5600X:

| Writing to native memory | Median |
|---|---|
| `pointer[i] = x` on a `CPointer<FloatVar>` | 330 us |
| Compute into a `FloatArray`, then `memcpy` | 16 us |
| `interpretPointed<FloatVar>(address + offset).value = x` | 14 us |
| `memcpy` of a finished, pinned array | 2 us |

1. Write mapped memory through raw addresses, in one small `inline` helper. Never index a `CPointer` in a loop.
2. Copy arrays that already exist with `memcpy`.
3. Call C once per pass, not once per command. A call from Kotlin/Native took about 110 ns, longer than most Vulkan
   commands. See [Speed](#speed).
4. Code that runs per draw is Kotlin `inline`, or does enough work to be worth a call. LLVM also inlines functions, but
   each then keeps its bookkeeping for the garbage collector. In tortis that made loops 4-5 times as slow.
5. No lambdas that are stored, no `List`, no boxed value classes and no objects per draw.
6. Never read mapped upload memory: it can be uncached.

## Commands and barriers

Vulkan needs its barriers before a render pass begins, but only the commands inside tell which resources it uses. So a
pass is recorded first:

1. `render { .. }` writes compact commands into a reused `LongArray`, and collects the resources of each bind group.
2. At the end of the pass, the tracker compares each use with the last known state and gathers the barriers.
3. The backend gets the barriers in one batch, then the commands. The Vulkan backend plays them back with one C function.

Copies are collected in the same way. They share one batch of barriers for as long as they don't depend on each other.

Applications declare nothing. The price is one pass over the array. wgpu works in a similar way. If it turns out to be
slow, `render(uses = ..)` can declare resources up front and record directly.

- State is tracked per buffer and per texture. Mips and layers come later, and only once they differ.
- The backend handles the image of the window itself, because it changes with each frame.
- Two dispatches in one compute pass that write the same buffer will get a barrier in between.
- Using a resource in conflicting ways within one render pass is an error that names it.
- Planned: turning tracking off for a resource, for code that knows better.
- Metal and WebGPU track hazards themselves at first. There, the tracker only validates.

The validation of Vulkan finds missing barriers, but only looks at what shaders read with
`syncval_shader_accesses_heuristic`. kfx turns that on. Without it, a test that left out buffer barriers passed.

Threads (planned): a command recorder belongs to one thread, and several can record at once. Each tracks its own first and last
uses, and submitting them in order resolves the transitions between them.

## Shaders

`kfx-slang` runs a pinned version of `slangc` at build time:

| Backend | Output |
|---|---|
| Vulkan | SPIR-V |
| Direct3D 12 | DXIL |
| Metal | MSL, compiled to a library on macOS |
| WebGPU | WGSL |

- **Bindings:** one `ParameterBlock` is one bind group: a descriptor set, an argument buffer, a descriptor table or a
  WebGPU bind group. A test shader compiled to all four targets this way (slangc 2025.11, 2026-12-24).
- **Indices:** use `VERTEX_INDEX` and `INSTANCE_INDEX` as semantics, which the plugin defines. They include
  `firstVertex` and `firstInstance`. Slang's `SV_VertexID` and `SV_InstanceID` don't for Vulkan and Metal, but do for
  WebGPU, so the plugin refuses them. Direct3D has no such semantic, so its backend will have to add the first index.
- **Loose parameters aren't allowed.** In that test, a buffer outside of a block took group 0 for itself and moved the
  others. The plugin reports an error.
- **Layout:** uniform blocks were laid out as `std140` for WGSL and with Metal's own rules for MSL. The plugin
  compares the offsets of all targets, and fails the build if a field differs. The fix is explicit padding.
- **Variants:** Slang generics and constants first, preprocessor definitions second. Variants are listed in the build.
  tortis specializes shaders while running, so it may need the Slang compiler as an optional module later.
- **Risk:** Slang's documentation calls its support for Metal and WebGPU work in progress. So every shader in this
  repository is compiled for all four targets from the start, also before those backends exist.

## Errors

- Mistakes in using the API throw, with the names of the resources.
- A lost device or an outdated surface is a result, not an exception, because it's normal.
- Debug builds check more, and turn on the validation layer. A message from it fails the tests.

## Tests

Only for logic that is easy to get wrong, and none for plain calls to a graphics API:

- The allocator, the upload ring, generations of handles, and freeing after the last use.
- The barrier tracker: a list of uses gives a list of barriers.
- The layout check and the code generation of `kfx-slang`.
- For each backend, one scene that is drawn off screen, with validation, whose pixels are checked.

## Order of work

1. **Vulkan triangle (done):** repository build, device, swapchain, a Slang shader, a Win32 window in the sample. It
   runs without validation messages, also while resizing and minimizing. Its frames make no objects on the Kotlin heap
   in a release build. A debug build makes about 55 per frame, because it doesn't optimize boxing away.
2. **Sprites (done):** buffers, textures, bind groups, uploads, barriers, the allocator. 100,000 moving sprites are
   measured against wgpu, see [Speed](#speed).
3. **Metal.** It differs the most, so it comes before the API settles.
4. **Direct3D 12.**
5. **WebGPU.**
6. What tortis needs beyond that: indirect drawing, timestamps, bindless textures, ray tracing.

Vulkan already covers Windows and Linux, so Direct3D 12 can wait.

## Speed

Measured on 2026-12-24 with `samples/sprites --bench` and `benches/wgpu-sprites` (wgpu 31.0.1), which do the same: move
100,000 sprites on the CPU, upload them, and draw them to a texture of 1280x720. Ryzen 5 5600X, RX 7700 XT, Windows 11,
release builds, three alternating runs of 1,000 frames:

| CPU time per frame, median | kfx | wgpu |
|---|---|---|
| All sprites in 1 draw | 968-978 us | 674-678 us |
| All sprites in 10,000 draws | 1,416-1,426 us | 1,445-1,565 us |

- With one draw, nearly all of the time is the loop of the application that moves the sprites. It took about 1,070 us in
  Kotlin and 770 us in Rust when timed by itself, on a busier computer. kfx added about 60 us, and wgpu about 100 us.
- For each further draw, kfx takes about 0.05 us and wgpu about 0.09 us.
- kfx makes no objects on the Kotlin heap, so it causes no garbage collection.
- With each command as a call from Kotlin, 10,000 draws took about 1,000 us longer.

## Known limits

- `kfx-vulkan` is only built for `mingwX64`. Linux needs its own `Platform.kt`, and shared code for two targets needs
  the binding to work with commonized cinterop, which hasn't been tried.
- One `VulkanBackend` device at a time: volk loads the functions of the driver into global variables. A table for each
  device would lift that.
- A frame always waits for the screen (FIFO). Other present modes come when something needs them.
- Windows blocks the loop of the sample while its window is dragged, so it doesn't redraw until then.
- Shader structs can have numbers, vectors, matrices with four rows, and other structs, but no arrays yet.
- No index buffers, mips, depth, compute or multisampling yet.
- `UploadMemory` doesn't check whether a write is inside of it.

## Open decisions

| Question | Proposal |
|---|---|
| Linux windows | Wayland first. `volk-kotlin` is built with only Wayland enabled, so X11 needs extra work |
| Render graph | Not in kfx. Reconsider if a second application needs one |
