# kfx

A light graphics library for Kotlin/Native: one API over Vulkan, Metal, Direct3D 12 and WebGPU, with shaders in
[Slang](https://shader-slang.org) and automatic barriers. Similar in scope to
[NVRHI](https://github.com/NVIDIA-RTX/NVRHI).

Its first user is tortis, a Kotlin port of Bevy, but it doesn't depend on it.

**Status:** draws a triangle with Vulkan on Windows. Nothing is published, and the API will change. The plan is in
[docs/DESIGN.md](docs/DESIGN.md).

## Try it

On Windows, with a JDK of version 17 or later:

```
./gradlew :samples:triangle:runReleaseExecutableMingwX64
```

The first build downloads the Slang compiler. Add `--validation` when running the program to check the use of Vulkan,
which needs the [Vulkan SDK](https://vulkan.lunarg.com).

## License

MIT or Apache 2.0, at your choice.
