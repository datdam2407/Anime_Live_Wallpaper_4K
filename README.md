<div align="center">
<img width="1200" height="475" alt="GHBanner" src="https://ai.google.dev/static/site-assets/images/share-ais-513315318.png" />
</div>

# Run and deploy your AI Studio app

This contains everything you need to run your app locally.

View your app in AI Studio: https://ai.studio/apps/07d3003a-15ae-4436-91aa-63fec1086c08

## Run Locally

**Prerequisites:**  [Android Studio](https://developer.android.com/studio)


1. Open Android Studio
2. Select **Open** and choose the directory containing this project
3. Allow Android Studio to fix any incompatibilities as it imports the project.
4. Create a `.env` file (or configure `local.properties` / environment variables; see `.env.example`) if you need custom debug or release AdMob settings.
5. Remove this line from the app's `build.gradle.kts` file: `signingConfig = signingConfigs.getByName("debugConfig")`
6. Run the app on an emulator or physical device
7. If you have already published your app in AI Studio, please [request upload key reset](https://support.google.com/googleplay/android-developer/answer/9842756#zippy=%2Crequest-an-upload-key-reset) in Google Play Console.

## AdMob Configuration

Debug builds are always locked to official Google AdMob test IDs. Release builds fail fast unless production AdMob is explicitly enabled and all 5 production IDs are provided in valid format (without Google's test publisher prefix `3940256099942544`).

Configure the following keys in `.env`, `local.properties`, or environment variables (or the AI Studio Secrets panel):

- `ADMOB_USE_PRODUCTION_IDS=true` (or alias `ADMOB_USE_PROD=true`)
- `ADMOB_PROD_APP_ID=ca-app-pub-XXXXXXXXXXXXXXXX~YYYYYYYYYY`
- `ADMOB_PROD_BANNER_AD_UNIT_ID=ca-app-pub-XXXXXXXXXXXXXXXX/ZZZZZZZZZZ`
- `ADMOB_PROD_INTERSTITIAL_AD_UNIT_ID=ca-app-pub-XXXXXXXXXXXXXXXX/ZZZZZZZZZZ`
- `ADMOB_PROD_NATIVE_AD_UNIT_ID=ca-app-pub-XXXXXXXXXXXXXXXX/ZZZZZZZZZZ`
- `ADMOB_PROD_REWARDED_AD_UNIT_ID=ca-app-pub-XXXXXXXXXXXXXXXX/ZZZZZZZZZZ`

Optional debug-only testing keys:

- `ADMOB_TEST_DEVICE_IDS` (comma/space-separated hashed AdMob test device IDs)
- `UMP_DEBUG_GEOGRAPHY_EEA=true` (forces EEA geography for UMP consent testing in debug builds)
