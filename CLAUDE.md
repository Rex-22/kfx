# kfx

Graphics library for Kotlin/Native. Read `docs/DESIGN.md` first, and keep it up to date with what you change.

- Test: `./gradlew :kfx-core:mingwX64Test :kfx-slang:test :kfx-vulkan:mingwX64Test`. The last needs a GPU and the Vulkan SDK.
- Check a backend: build `:samples:triangle:linkReleaseExecutableMingwX64`, and run the program with
  `--validation --frames=300`. It fails on validation messages, and on objects made per frame.
- Measure: run the program of `:samples:sprites` with `--bench`, and `cargo run --release` in `benches/wgpu-sprites`
  after it. Take turns, because the results depend on what else the computer does.
- After changing barriers, leave some out and see that the GPU test fails.
- Write tests only for critical parts and logic, not for plain calls to a graphics API.

## Git

- Never credit or co-sign an agent in a commit. A hook in `.claude/` blocks it; don't work around it.
- Small atomic commits: one logical change each, with its tests, and the build passing.
- Conventional commits: `feat(vulkan): ...`, `fix(core): ...`, `test`, `docs`, `refactor`, `perf`, `build`, `chore`.
