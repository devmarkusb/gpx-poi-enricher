# Google Play declarations

Google rejects releases whose Data safety form does not match what the app and its SDKs send.
These files keep the two in step.

| File | Role |
| ---- | ---- |
| `data_safety.csv` | The Data safety form, exported from Play Console and uploaded from here |
| `declarations.json` | Reviewed permissions and libraries, plus the answers the CSV must contain |

## When CI reports an unreviewed permission or library

1. Look up what the SDK collects in the [Google Play SDK Index](https://play.google.com/sdks).
2. If the answers change, edit the form in Play Console, export it again, and update `data_safety`
   in `declarations.json`.
3. Check the declarations that have no API (see below) and the privacy policy.
4. Run `python3 scripts/play_declarations.py accept` and commit the result.

## Uploading

The **Android data safety** workflow runs when `android/play/data_safety.csv` changes on `main`,
or manually. It uses `PLAY_SERVICE_ACCOUNT_JSON`. An upload overwrites the answers in Play Console.

To upload locally, run `bundle exec fastlane upload_data_safety` in `android/`. Add
`validate_only:true` to check the file without contacting Google.

## Still manual in Play Console

- Advertising ID declaration (**App content → Advertising ID**)
- Checking **Publishing overview** after an upload, and sending the changes for review if they are
  waiting there
