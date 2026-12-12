# 5broz — security notes (batch 1, 4.96)

## What changed
- Profile PINs are verified on the server (`/api/profiles`) with a lockout /
  cool-down after repeated failures. The PIN itself never reaches the app;
  the app only learns `has_pin`. Profile create/update/delete also go
  through the server, so no client touches the `pin` column directly.
- Subtitles (`/api/subtitles`), Trakt (`/api/trakt`) and the subtitle proxy
  (`/api/sub`) are house-only: the app sends the household token
  (`x-house` header, or `?h=` on player links).
- The household token is encrypted on the device (AndroidKeyStore AES-GCM,
  migrated from the old plain copy) and the app opts out of Android backup
  and device transfer entirely.
- Self-update is HTTPS-only and verifies the APK's SHA-256 against the
  fingerprint published by `/api/appversion` before installing; a mismatch
  deletes the download and refuses. CI also publishes `5broz.apk.sha256`
  next to the APK on the `latest` release.
- Live favourites + subtitle settings sync per profile through
  `/api/profiles` into the `profile_sync` table (see `supabase/batch1.sql`
  in 5broz-web). Until that SQL runs once, sync is a quiet no-op.

## Signing key: getting it out of the repo (no breaking change)
Today `app/5broz.jks` is committed (public repo) and only its password is a
CI secret. The Gradle build already prefers a key at `KEYSTORE_PATH`; the one CI
snippet that decodes the secret into that path is ready in
`ci/keystore-secret-workflow.md` (the integration that pushes code here
lacks GitHub's workflows permission, so that file could not be landed
automatically). Once it is pasted in, removal is a two-step, non-breaking move:

1. Adnan, once: encode the current keystore and add it as a GitHub Actions
   secret named `KEYSTORE_BASE64` in Danio9910/5broz-tv
   (Settings → Secrets and variables → Actions):
   `base64 -w0 app/5broz.jks` — paste the output as the secret value.
   (Do this on your own machine; never paste it in chat.)
2. Paste the CI snippet from `ci/keystore-secret-workflow.md`, then after
   one green build that logs "Signing key: from secret", remove the
   file from the repo: `git rm --cached app/5broz.jks` and commit.
   `.gitignore` already covers `*.jks` / `*.keystore`.

Until step 1 happens the committed file remains the fallback, so nothing
breaks. Note the keystore also stays in git history — removing it from the
tree stops casual discovery, it does not erase history.

## Key rotation (planned, breaking — do not rush)
Rotating to a brand-new signing key means Android treats the app as a
different publisher: every family device must uninstall and reinstall
(losing on-device data such as the live login, which must be re-entered).
That is a planned family session, not a silent update. Do it only when
everyone is ready, keep the old key until the last device has moved, and
announce the reinstall in the update notes. The password staying secret is
what protects the current key in the meantime.
