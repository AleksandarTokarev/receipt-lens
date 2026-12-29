# Receipt Lens 1.0

Receipt Lens is an independent Android 7.0+ app. Scanning works offline. The optional login, receipt registration and report features use the MojDDV service directly. This app is unaffiliated with UJP. Automated tests use simulated responses. The service interface can change without notice.

## Try it

1. Download the APK from the [Receipt Lens 1.0 release](https://github.com/AleksandarTokarev/receipt-lens/releases/tag/1.0) or build the source in Android Studio. The application ID is `local.receiptlens`, so it can coexist with MojDDV.
2. Select **Open photo** and pick the [demo image](OfflineDemo.png). Expect **From photo · 23 B** and `OFFLINE-DEMO-1234567890`. Keep both demo codes offline. They are not fiscal receipts.
3. Choose the [synthetic folded example](FoldedDemo.png) to exercise automatic grid correction. Expect **Code read after correction** and **From photo · 75 B**. This is generated test data, unrelated to any actual receipt.
4. For a camera check, display either demo on another screen. Keep the whole square and a margin in view, then tap the preview to focus. Try 2× from farther back if the phone struggles at close range.
5. Try a real receipt. Results show the byte count and either readable UTF-8 text or the exact binary message encoded in Base64. Base64 is reversible. Treat it as private. Monetary values are supplied by UJP.

## Record the screen

Use Android’s screen recorder or screenshot controls. Receipt Lens allows capture on every screen, including the camera preview, receipt details, reports and profile. **Profile shows the full bank account number.** Keep it out of shared recordings. Use the demo images above if you plan to share a recording.

## Change the app language

Tap **Config** (**Поставки** in Macedonian) in the bottom menu. Choose **MK · Македонски** or **EN · English**. The change takes effect immediately and keeps your current scan and session. The choice stays on this device across restarts and logout. No sign-in or connection is required. Until you make a choice, the app uses the first supported language in your phone’s language list, with English as the fallback.

## Report an irregularity

1. Tap the **horn** in the top right. If prompted, sign in to return to the form. Tap **?** for examples of receipt irregularities.
2. Enter the business name, location and a description of up to 300 characters. The location is the address you type. The app does not request GPS access.
3. Optionally tap **Add photo** to use the rear camera. Tap the preview to enlarge it, retake it or remove it. The app keeps this photo separate from the receipt scanner and re-encodes it as a JPEG without camera metadata.
4. Tap **Review report**. Check the details, your email and whether a photo is attached. **Send to UJP** submits the form, your sign-in email and the optional photo. Canceling the review returns to editing.

Drafts stay in memory when switching tabs. Discarding a draft, signing out, session expiry, successful submission or closing the app process clears the draft. If delivery is unconfirmed, the app prevents resending that draft. Check with UJP before submitting another report about the same incident.

## Optional account features

- **Profile** shows the installed Receipt Lens version even when signed out. Sign in with your e-PDD email and password followed by your four-digit MojDDV PIN. Set up the PIN in the official app first. Once signed in, you can see your name, email, **User ID / Кориснички број**, session status and refund bank account. If the ID or bank account is unavailable after upgrading, sign out and sign in once to refresh the profile. You can return to a scan made before sign-in.
- **Change PIN / Промени ПИН** is available on the PIN sign-in screen and in **Profile** while signed in. Enter your e-PDD password and the new four-digit PIN twice. You don’t need the old PIN. Review the account and confirm. After UJP confirms the change, the app clears the saved session and asks you to sign in with the new PIN. Older sessions may also require your email and password again. If the outcome is uncertain, the app signs you out locally without retrying. Check your PIN in the official MojDDV app before trying again.
- **Change bank account** lets you enter a 15-digit number and your e-PDD password. Review the number and confirm to send the change to UJP. If the outcome is uncertain, verify the number in MojDDV before trying again. The app never retries a change automatically.
- **Scan** keeps the last result in memory. Select **Submit to UJP**, review the account in the dialog and confirm only for a real receipt that you want to register. The request contains the original barcode encoded in Base64 and the app language. The photo stays on the phone. An accepted response shows the merchant, date and turnover. Duplicate or ambiguous results do not count as a new success. If the outcome is uncertain, check your official history before trying again.
- **Reports** opens on the current quarter in Skopje. Choose any period since July 2019. Tap **Refresh** to load updates. Registering a receipt clears all three cached reports.
  - **Daily** groups receipts by the date you scanned them. Each entry shows the merchant, issue date and time, and turnover. Voided receipts are marked. The first page appears while the app fetches more pages, up to 100 receipts or 20 requests per batch. Use **Show more** to continue or **Try again** to resume after an interruption.
  - **Monthly** shows the reported refund to two decimal places, turnover, VAT, the refund breakdown and the receipt count for the selected month.
  - **Quarterly** shows the refund rounded to whole MKD. The ring, limit, remaining amount and any excess depend on UJP providing a quarterly limit. Turnover, VAT and category values keep two decimals.
- **Logout** clears the local session, profile, scan and reports. The client also requests logout from UJP. It warns if the server cannot confirm logout. A new session is required after expiry.

The Android app supports English and Macedonian. Camera permission is optional for photo imports. The Internet permission enables account features. Requests go directly to the [MojDDV host identified by UJP](https://www.ujp.gov.mk/mk/javnost/soopstenija/pogledni/721?print=1) over HTTPS with redirects disabled. The app has no analytics or intermediary server. A successful login saves session cookies, user ID, email, name and the bank account number if supplied in encrypted, backup-excluded app storage using [Android Keystore](https://developer.android.com/privacy-and-security/keystore). A saved session is checked with UJP at startup. If verification is unavailable, scanning still works. The app does not save passwords, PINs, photos, reports or barcode content to disk.

## Implementation

[CameraX](https://developer.android.com/media/camera/camerax/analyze) supplies frames on a background executor. The analysis stream requests 1920 × 1080 with device fallback and discards stale frames. [ZXing-C++](https://github.com/zxing-cpp/zxing-cpp/tree/master/wrappers/android) reads the luminance plane and restricts detection to Data Matrix. Every fourth analyzed frame uses additional processing. For photos, a second thresholding method runs if the first finds nothing. The reader declines results with more than one detected symbol.

When ZXing locates one square but cannot decode it, [MatrixPatch](app/src/main/java/local/receiptlens/MatrixPatch.java) samples the area inside the corners, accounting for camera rotation, crop and row padding. [GridRecovery](app/src/main/java/local/receiptlens/GridRecovery.java) uses the spacing between printed edges to estimate the grid size and follows local shifts across the paper. It tries horizontal and vertical folds and several ink thresholds. [MatrixReader](app/src/main/java/local/receiptlens/MatrixReader.java) sends the sampled cells back through ZXing and requires a successful decode. This extra work happens automatically.

If those attempts fail, [MatrixLocator](app/src/main/java/local/receiptlens/MatrixLocator.java) searches for connected ink along the two solid sides of a Data Matrix. [MeshRecovery](app/src/main/java/local/receiptlens/MeshRecovery.java) follows the grid in both directions and measures each cell against nearby ink and paper. It checks the timing and finder patterns before restoring the outer guide marks for ZXing. Data and error-correction cells come from the image. Multiple detections of the same physical code can agree, but two distinct readable receipts remain ambiguous.

The original correction handles square grids up to 96 cells per side. The additional search targets square symbols from 32 to 80 cells per side. Severe blur, a clipped border, heavy glare or missing print can still prevent a read. Try flattening the receipt and retaking the photo under even light.

The [confirmation rule](app/src/main/java/local/receiptlens/ReadGate.java) requires two identical, nonempty byte arrays within 1.5 seconds. A different value replaces the candidate. This is an experimental choice to test on real phones. A single photo uses one decode. During a scan, the candidate is held in memory and cleared on replacement, confirmation or camera stop. No code or assets from MojDDV are linked into this app.

## Build and test

Open this directory in Android Studio with Android SDK 36 and JDK 17 or newer. In PowerShell with the SDK configured, run the following.

```powershell
.\gradlew.bat :app:assemblePersonal :app:testDebugUnitTest :app:lintDebug
```

The output is `app/build/outputs/apk/personal/app-personal.apk`. The personal build is non-debuggable and uses the existing local development signing key for upgrades. Use a dedicated release key for public distribution. To repeat the device tests, launch a clean Android 15 emulator and run `.\gradlew.bat :app:connectedDebugAndroidTest` with only that emulator connected.

- Three [JVM tests](app/src/test/java/local/receiptlens/ReadGateTest.java) passed for matching, timing, reset and duplicate suppression.
- Eleven [scanner tests](app/src/androidTest/java/local/receiptlens/MatrixReaderTest.java) passed on an Android 15 emulator. They cover binary data, faint print, rotation, inversion, blank and QR-only input, neighboring symbols, padded camera rows, both fold directions, incomplete data, wrinkled symbols near a logo, two wrinkled receipts and the ordinary scan path.
- Three private photos were also tested offline at six sizes and eleven angles each. All 198 reads matched the independently decoded reference bytes. For each photo, simulated camera frames gave two matching reads in all four camera orientations. The photos and references are excluded from the build.
- In a separate private test, the photo and simulated camera paths matched an independently recovered 136-byte reference from a real folded receipt. The camera test covered all four rotations. Both paths also matched at 11 additional scales from 0.55× to 3×. The receipt and its payload are excluded from the project and build.
- Thirty [account and language tests](app/src/androidTest/java/local/receiptlens/AccountTest.java) used a local HTTP interceptor that never opens a socket. They covered language switching, login, user ID and version display, cookie rotation, session restoration and expiry, logout, receipt submission, bank account updates and cancellation, monthly and quarterly amounts, daily pagination and interrupted requests. PIN tests cover both entry points, masked fields, validation, cancellation, rejected or uncertain changes and signing in again. Irregularity tests cover form validation, confirmation, optional JPEG attachments, draft removal and uncertain delivery. The sample values and credentials are confined to tests.

There is no physical-camera benchmark yet. To measure improvement, compare time to first confirmed read and failure rate on the same phones and receipts. Record only timing and outcomes. Separate local read failures from service rejections.
