# Receipt Lens

[Македонски](docs/README.mk.md) · Android 7.0+ · [MIT license](LICENSE)

Scan fiscal receipts from North Macedonia with your camera or **open a photo from your gallery**. Receipt Lens reads the square Data Matrix barcode on your phone, even offline. Sign in with your MojDDV account to register receipts and track your VAT refund.

**[Download Receipt Lens 1.0 for Android](https://github.com/AleksandarTokarev/receipt-lens/releases/download/1.0/ReceiptLens-1.0.apk)** · [Release details](https://github.com/AleksandarTokarev/receipt-lens/releases/tag/1.0) · [Build from source](#build-from-source)

Open the downloaded APK on your phone to install it alongside MojDDV. Receipt Lens is an independent app, unaffiliated with North Macedonia’s Public Revenue Office (UJP).

## From scan to refund

| Scan · Скенирај | Profile · Профил | Reports · Извештаи |
| :---: | :---: | :---: |
| [<img src="docs/screenshots/scanner.jpg" width="234" alt="Camera view with a square guide, three zoom levels, a light and Open photo">](docs/screenshots/scanner.jpg) | [<img src="docs/screenshots/profile.jpg" width="234" alt="Signed-in profile with personal details covered and a button to return to the receipt">](docs/screenshots/profile.jpg) | [<img src="docs/screenshots/quarterly-report.jpg" width="234" alt="Quarter selector and a ring showing the VAT refund by category and the remaining allowance">](docs/screenshots/quarterly-report.jpg) |

1. **Read the code.** In **Scan**, keep all four corners inside the guide and tap to focus. You can also tap **Open photo** (Отвори слика) and choose a picture containing one code. Both options work without signing in.
2. **Review the result.** The app shows the decoded message and its size in bytes. **Two matching reads** means the camera read the same data twice within 1.5 seconds. A photo needs one successful read. Nothing has been submitted yet.
3. **Sign in to submit.** If prompted, enter your e-PDD email and password, then your four-digit MojDDV PIN. If you don’t have a PIN yet, set one up in the official MojDDV app first. In **Profile**, tap **Return to receipt**.
4. **Register the receipt.** Choose **Submit to UJP** (Испрати до УЈП), check the account and confirm.
5. **Check the response.** Look for **Registered with UJP** and the merchant, issue date and amount. If you lose the connection before confirmation, check **Reports** before trying again.

**Folded or faint receipt?** The scanner tries to follow bends in the printed grid and adjust for uneven ink. For a better read, flatten the paper under even light and leave a small margin around the code. If the camera struggles up close, step back and try **2×**.

> **Try it offline.** Save the [sample code](scanner/OfflineDemo.png) or the [folded example](scanner/FoldedDemo.png) to your phone and select **Open photo**. The first reads `OFFLINE-DEMO-1234567890`. The second should show **Code read after correction** and **75 B**. These are test codes. Please don’t submit them to UJP.

## Read your reports

**Reports** opens on the current quarter. Tap the period above the chart to choose another one.

- **Quarterly** shows the refund in the center of the ring. Green represents Macedonian goods and services, and blue represents other goods and services. Gray shows how much of the quarterly limit remains.
- **Monthly** shows turnover, VAT, the refund by category and the receipt count for the selected month.
- **Daily** lists receipts by the date you scanned them. Each row shows the merchant, when the receipt was issued and the amount. Use **Show more** to load another batch of up to 100 receipts.

## Account and settings

| Change PIN | Report an irregularity | Config · Поставки |
| :---: | :---: | :---: |
| [<img src="docs/screenshots/change-pin.jpg" width="234" alt="Change PIN form with fields for the e-PDD password, new PIN and confirmation">](docs/screenshots/change-pin.jpg) | [<img src="docs/screenshots/report-irregularity.jpg" width="234" alt="Business, location and description fields with an optional photo and a review button">](docs/screenshots/report-irregularity.jpg) | [<img src="docs/screenshots/language.jpg" width="234" alt="Language settings with Macedonian selected and English available">](docs/screenshots/language.jpg) |

**Profile** shows your name, email, user ID, session status and refund bank account. The app version is visible even when signed out. To update your refund details, tap **Change bank account**, enter the new 15-digit number and your e-PDD password, then review and confirm.

**Change PIN** (Промени ПИН) is available in Profile and on the PIN sign-in screen. Enter your e-PDD password, choose a new four-digit PIN and repeat the PIN to confirm. Once UJP confirms the change, sign in again with the new PIN.

**Report an irregularity.** If a business fails to issue a fiscal receipt, tap the horn in the top right. Enter the business name and location, describe what happened in up to 300 characters and optionally take one photo. Tap **Review report** to check the details. **Send to UJP** sends the report with your sign-in email and any attached photo.

**Config** (Поставки) switches between **Македонски** and **English** immediately. The app remembers your choice after logout.

## Privacy

- Receipt registration sends the decoded barcode and language directly to UJP over HTTPS. The receipt photo stays on your phone. Photos attached to irregularity reports are sent separately with those reports.
- The app encrypts saved session and profile data using Android Keystore. It does not save your password or PIN. **Logout** clears the local session.
- Screen recording is enabled. Hide your account details, report totals and decoded barcodes before sharing a recording or screenshot.

## Build from source

Open [`scanner/`](scanner/) in Android Studio with Android SDK 36, or run the Gradle wrapper from that directory.

```sh
sh gradlew :app:assembleDebug
```

On Windows, run `.\gradlew.bat :app:assembleDebug`. The APK is written to `scanner/app/build/outputs/apk/debug/app-debug.apk`.

See [how barcode recovery works](scanner/README.md#implementation) and [how to run the tests](scanner/README.md#build-and-test). Account tests use simulated UJP responses.
