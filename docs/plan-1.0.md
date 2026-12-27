# BookahPDF for Android 1.0: design and plan

A fast PDF reader. It opens a PDF from any app, and saves it to the phone or to Nextcloud when the user asks. Updates come from this repository's releases.

## Rules
- The page comes first: no sign-in and no start screen before a PDF.
- An opened PDF is copied to private storage at once (the access other apps give can end). Reading, saving and uploading all use that copy.
- Nothing is saved outside the app without a tap. Nothing on the phone or on Nextcloud is ever overwritten.
- "Saved" is shown only after Nextcloud confirmed it. Until then it says "waiting".
- English and Greek. minSdk 31. No analytics.

## Parts (`android/app/src/main/kotlin/dev/bookah/pdf`)
| File | Job |
| --- | --- |
| `data/Names.kt` | safe file names, numbered names |
| `data/Library.kt` | the private copies, the recent list, the last page, clean-up |
| `data/CloudFiles.kt` | Nextcloud: user id, folders, upload that never overwrites |
| `data/Uploads.kt` | the queue that survives a restart, and what each answer means |
| `data/Updates.kt` | newest release, download, checks |
| `UploadWorker.kt` | runs the queue in the background |
| `ReaderActivity.kt`, `ReaderFragment.kt` | the page (`androidx.pdf` `PdfViewerFragment`) |
| `MainActivity.kt`, `ui/` | recent files, Settings, saving, sign-in |

## Order
1. Data parts, each with JVM tests (MockWebServer for Nextcloud and GitHub).
2. Reader, then the save sheet, then Settings and updates.
3. Emulator on Android 16: made-up PDFs (long, password, images only, damaged, Greek name), saving to a local test server, the minified release build, start time.
4. Signed release, then an update from an older build signed with the same key.

## Easy to miss
- The upload succeeded but the answer was lost: the retry must recognise its own file instead of making a second copy (SHA-256 checksum).
- A Wi-Fi sign-in page answers 200 or redirects: never "saved".
- Greek names take two bytes a letter: the 255-byte limit is in bytes.
- The login name can differ from the user id in the file address.
- Two PDFs opened from two apps at the same time.
