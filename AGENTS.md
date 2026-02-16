# Repository Guidelines

## Project Structure & Module Organization
This repository is a multi-client photo app MVP:
- `backend/`: Rust API server (`axum` + `rusqlite`), image scan/index, and embedded web assets.
- `web-admin/`: React + Vite + TypeScript admin UI (`src/pages`, `src/components`, `src/api`, `src/hooks`).
- `android/`: Android app (Kotlin + Compose) under `app/src/main/java`.
- `scripts/`: build/deploy scripts for Unraid.
- `dist/`: packaged release binaries (generated artifacts).

Keep source changes in module-local directories; avoid editing generated outputs like `backend/target/`, `android/app/build/`, or `web-admin/dist/`.

## Build, Test, and Development Commands
Run from repository root unless noted:
- `cd backend && cargo run`: start backend locally (default `0.0.0.0:8080`).
- `cd web-admin && npm install && npm run dev`: run admin UI with `/api` proxy.
- `cd web-admin && npm run build`: produce frontend bundle.
- `./scripts/build_backend_unraid.sh`: build web bundle, embed into backend, then create Linux release binary in `dist/`.
- `cd android && ./gradlew assembleDebug`: build Android debug APK.

## Coding Style & Naming Conventions
- TypeScript/React: 2-space indentation, `PascalCase` for components, `camelCase` for functions/variables, hooks prefixed with `use`.
- Rust: use `rustfmt` defaults (4 spaces), `snake_case` for functions/vars, `PascalCase` for types.
- Kotlin: 4-space indentation, `PascalCase` classes, `camelCase` members.
- Prefer clear, small functions over abstraction-heavy patterns.

## Testing Guidelines
There is no complete project-level automated test suite yet. For every change, run minimum checks:
- `cd backend && cargo test && cargo fmt --check && cargo clippy -- -D warnings`
- `cd web-admin && npm run typecheck && npm run build`
- `cd android && ./gradlew testDebugUnitTest assembleDebug`

If you add core logic, include module-appropriate tests (`*_test.kt`, Rust `#[cfg(test)]`, or UI behavior checks).

## Commit & Pull Request Guidelines
Current history follows Conventional Commits (example: `feat: ...`). Use prefixes like `feat:`, `fix:`, `refactor:`, `docs:`.

PRs should include:
- clear scope and motivation,
- affected modules (`backend`, `web-admin`, `android`),
- manual verification steps and results,
- screenshots/videos for UI changes,
- linked issue/task when applicable.

## Security & Configuration Tips
Do not commit real credentials or private photo paths. Configure runtime values via environment variables such as `PHOTO_ADMIN_USER`, `PHOTO_ADMIN_PASS`, `PHOTO_ROOT_DIR`, and `PHOTO_DB_PATH`.
