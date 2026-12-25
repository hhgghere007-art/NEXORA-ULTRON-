# NEXORA ULTRON: build, test and migration report (24 December 2026)

## Verified
| Check | Result |
|---|---|
| TypeScript type-check | Pass |
| Frontend tests | 286/286 pass (original: 293/293; 7 tests removed with the donation and supporter-key code) |
| Frontend production build | Pass |
| Python tests | Packaged copy: 67 distinct failures against 66 in the original; the 2 not in the original list passed when run alone |
| Ruff on `src`, `tests` | Pass (`examples` has 11 findings; original had 12) |
| Shell syntax, Tauri JSON, Android XML | Pass |

## Not verified
- No APK, AAB or desktop installer: no Rust or Android SDK was available. **The Rust and Kotlin edits have not been compiled**, including the package rename.
- No runtime, on-device or visual testing.
- The native Python extension was not built, which may explain some of the existing test failures.
- PowerShell installer not executed. mkdocs site not built.

## You need to supply
- Android release keystore and signing setup (none is in the Gradle file).
- Desktop code-signing certificate; updater key pair and release URL if you want auto-update.
- AI provider, connector/OAuth, Supabase and PostHog credentials for the features you use.
- Secrets for the CI workflows. Review `.github/workflows` before enabling: they publish on pushes and tags.
- Your own download host (`VITE_DOWNLOAD_BASE_URL`).

## Behaviour changes
- New app IDs: installs as a new app. Existing installs do not upgrade and their app data does not carry over.
- Desktop app no longer downloads source on first launch; set `OPENJARVIS_ROOT`.
- Installers need `OPENJARVIS_REPO_URL` set to your source folder.
- In-app updates are off until configured.
- Donation screens and supporter keys removed.

## Still open
- "Ultron" remains as the wake word, spoken name, command, package name and in much in-app and docs text.
- Docs under `docs/` were cleaned of links, not rewritten; check them for stale instructions.
- Twitter bot example needs `<OWNER>/<REPO>` filled in before it can file issues.
- Upstream OpenJarvis references remain (attribution, `OPENJARVIS_*` variables, some docs).
- A full security audit was not done; only a pattern scan for secrets, which found test placeholders only. See `SECURITY-ASSESSMENT.md`.
- Check that you have the right to the name "Ultron" (a Marvel character) before publishing.
