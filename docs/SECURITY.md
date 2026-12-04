# Security notes

How PCPlay applies the project's publishing rules. The app is fully offline
with no backend, so rate limiting, row level security, public tables and
authenticated routes have nothing to apply to.

| Rule | How it is met |
|---|---|
| Keys stay server-side / no keys in GitHub | The app uses no API keys. The release signing key lives only in GitHub Actions Secrets; `.gitignore` blocks `*.jks`, `*.keystore`, `local.properties` and `.env`. |
| Sanitise user input | Archive entries go through `SafePaths.resolveArchiveEntry` (blocks `../`, absolute paths, drive letters, null bytes; canonical-path check). Folder and file names go through `SafePaths.sanitizeSegment`. Titles and log text go through `TextSanitizer`. Imports are capped by file count, total size, folder depth, free space and compression ratio (zip bomb). Symlinks in archives are skipped. |
| No stack traces to users | `UserMessages` shows short friendly messages in release builds. Crashes are saved to a private file on the phone and the next start shows only a plain notice. |
| No admin or debug endpoints | Release builds are `debuggable=false`, minified, and strip `Log.v/d/i`. `AppLog` writes nothing in release. The app has no internet permission, no exported services and no backup (`allowBackup=false`). |
| Audit log | Local only: imports, launches, renames, removals, failures and crashes. Kept for 365 days or 5,000 entries. Never uploaded. |

Storage access uses Android's own picker only, so PCPlay sees just the folders
and files the user chose. It requests no storage permission.
