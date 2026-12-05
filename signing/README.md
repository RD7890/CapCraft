# Signing

The one key every CapCraft APK is signed with, so an update always installs over the last.

| File | What it is |
|---|---|
| `capcraft-release.p12` | The key and its certificate (PKCS12, RSA 4096, valid until 2126), alias `capcraft` |
| `signing.properties` | Where the key is, its alias and passwords, and the SHA-256 of its certificate |

**Certificate SHA-256:** `6B:A1:0F:C6:84:4A:FB:A9:50:11:1D:0F:E5:E9:44:64:20:13:6D:86:E9:B4:B9:AA:32:B9:A1:F2:69:87:E1:91`

## Where it is used

- **Gradle** (`src/crates/capcraft-android/android/app/build.gradle.kts`) reads `signing.properties`, so a
  release build on any machine, and in the workflows, is signed with this key. The environment variables
  `CAPCRAFT_KEYSTORE`, `CAPCRAFT_KEYSTORE_PASSWORD`, `CAPCRAFT_KEY_ALIAS` and `CAPCRAFT_KEY_PASSWORD`
  name another key instead, if a build is given one. `-Pcapcraft.unsigned=true` (F-Droid) skips signing.
- **`release.yml`** builds with it and refuses any APK whose certificate is not the `sha256` pinned here:
  a tag's release and a manual dry run alike.
- **`check.yml`** fails at once if the key's certificate is not the one pinned.

## Keep it

- **Never replace or delete this key.** Android refuses to install an update signed with a different
  key over an installed app: every user would have to uninstall first and lose their projects.
- **Back it up** somewhere outside this repository too.
- It is committed with its passwords, so **anyone who can read this repository can sign an APK as
  CapCraft** and Android would accept it as an update. That is fine while the repository is private
  or the app is a beta; before a public release, move the key out of the repository (keep the file
  in a secret, as `release.yml` did before) and ask for the workflow to be changed back.
- If the key must change anyway, make a new one with `keytool -genkeypair -keystore capcraft-release.p12
  -storetype PKCS12 -alias capcraft -keyalg RSA -keysize 4096 -validity 36500`, and put its passwords and
  `keytool -list -v` SHA-256 in `signing.properties`.
