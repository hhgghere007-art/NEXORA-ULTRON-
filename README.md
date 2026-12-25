# NEXORA ULTRON

A personal AI assistant for Windows and Android, with voice, chat, tools and "Pilot" (the assistant operates the mouse or touchscreen for you). The Python backend also runs on macOS and Linux.

| | |
|---|---|
| Brand | NEXORA |
| Developer | TAJUL ISLAM |
| Organization | NEXORA APPLICATION PROVIDER |
| Location | Dhaka, Bangladesh |
| Contact | nexoraofficialapplication@gmail.com |

The assistant's spoken name and wake word remain "Ultron", and the command is `ultron`.

## Architecture

- `src/ultron/`: Python backend (agents, engines, tools, server, CLI)
- `rust/`: native extension crates
- `frontend/`: React and Vite UI; `frontend/src-tauri/` is the desktop shell
- `android/src-tauri/`: Android app (`com.nexora.ultron`)
- `deploy/`, `scripts/`, `tests/`, `docs/`

## Requirements

Python 3.11 to 3.13, [uv](https://docs.astral.sh/uv/), Node.js 22.22+, npm 11.19+ (below 12). Native builds also need Rust; Android needs the Android SDK, NDK and JDK 17.

## Install and run

```bash
uv sync --extra dev --extra server
uv run maturin develop --manifest-path rust/crates/ultron-python/Cargo.toml
cd frontend && npm ci && npm run build && cd ..
uv run ultron init
uv run ultron serve --port 8000
```

## Build apps

```bash
cd frontend && npm run tauri build            # desktop installer
cd frontend && npm run build                  # web assets used by Android
cd android && npx --prefix ../frontend tauri android build --apk --aab --target aarch64
```

See `android/README.md` for SDK setup. Release APK/AAB files need your own signing keystore.

## Configuration

Copy `.env.example` to `.env` and fill in only what you use. Never commit `.env` or signing keys. `ultron doctor` checks the setup.

## Troubleshooting

- `EBADENGINE` from npm: use `npx npm@11.19.0 ci`.
- "source folder not found" in the desktop app: set `OPENJARVIS_ROOT` to this folder. The app no longer downloads source code from a remote repository.
- Tests that need the native extension fail until `maturin develop` has run.

The `OPENJARVIS_*` variable names are kept so existing configurations keep working.

## License and attribution

Apache License 2.0. This product is a modified version of Open Ultron, which derives from OpenJarvis. See [LICENSE](LICENSE) and [NOTICE](NOTICE).
