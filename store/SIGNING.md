# Release signing (Play Store)

The upload key is NOT in git. `android/app/build.gradle` reads `android/keystore.properties` (git-ignored) if it exists.

## Create the upload key (once; keep a backup off this Mac, e.g. password manager + encrypted drive)
```bash
mkdir -p ~/Keys
~/.jdks/jdk-21.0.13.1+2/Contents/Home/bin/keytool -genkeypair -v \
  -keystore ~/Keys/quran-drive-upload.jks -alias upload \
  -keyalg RSA -keysize 4096 -validity 10000
```
(keytool asks for the passwords and your name; type them yourself.)

## android/keystore.properties
```
storeFile=/Users/yiasirahmed/Keys/quran-drive-upload.jks
storePassword=...
keyAlias=upload
keyPassword=...
```

## Build the bundle
```bash
cd ~/Arabic/"Quran Drive" && npm run sync && cd android && JAVA_HOME=~/.jdks/jdk-21.0.13.1+2/Contents/Home ./gradlew bundleRelease
```
Output: `android/app/build/outputs/bundle/release/app-release.aab`. Upload it in Play Console with **Play App Signing** on (Google keeps the app signing key; ours is only the upload key, so a lost upload key can be reset).

Bump `versionCode` (and `versionName`) in `android/app/build.gradle` for every upload.
