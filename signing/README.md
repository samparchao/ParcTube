# Signing key

Every ParcTube build must be signed with the same key, or Android refuses to install it as an
update (and the in-app updater can't work).

- **CI** reads the key from the `PARCTUBE_KEYSTORE_B64` repository secret (base64 of the keystore)
  and writes it to `signing/parctube.keystore`, which is git-ignored. Never commit the keystore.
- **Local builds** use `signing/parctube.keystore` if present, otherwise `~/.android/debug.keystore`.

Keystore settings: store and key password `android`, alias `androiddebugkey`
(the standard debug-key layout, which is what signed the first builds on the TV).
