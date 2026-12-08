# Security Policy

## Reporting a vulnerability

Please **do not** open a public issue for security problems. Instead, use
GitHub's **private vulnerability reporting** (Security tab → Report a
vulnerability) or open a minimal issue asking for a contact channel.

Include what you can: affected version/commit, steps to reproduce, and impact.
You can expect an initial response within a few days.

## Scope notes

- Aura has no accounts, backend or analytics. Besides media and artwork, update-enabled builds contact the official GitHub release endpoint. Before offering an APK to Android, Aura verifies the asset digest, package name, release version, increasing version code and signing certificate against the installed app. Automatic checks can be disabled under Settings → About.
- Developer cards are loaded as plain JSON from the Aura site. Aura sends form answers to Formspree only on explicit submission. External HTTPS links open through Android.
- Downloaded audio files and the Room database live in app-specific storage;
  the JSON backup contains source URLs and tags only (no file paths).
